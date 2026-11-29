package com.querysense.analytics.clarification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.querysense.analytics.intent.AmbiguityCandidate;
import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.FilterOperator;
import com.querysense.analytics.intent.IntentAnalysis;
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
import com.querysense.analytics.semantic.AnalyticsSchema.Table;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.semantic.SemanticDefinitions.Calculation;
import com.querysense.analytics.semantic.SemanticDefinitions.Dimension;
import com.querysense.analytics.semantic.SemanticDefinitions.DimensionKind;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import com.querysense.analytics.semantic.SemanticDefinitions.SynonymMatch;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmException;
import com.querysense.llm.LlmRequest;
import com.querysense.llm.LlmResult;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static com.querysense.analytics.clarification.ClarificationResolution.Issue.*;
import static com.querysense.analytics.clarification.ClarificationResolution.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ClarificationServiceTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-02T12:00:00Z"), ZONE);
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();
    private static final TimeRange LAST_MONTH = new TimeRange(Instant.parse("2026-01-31T18:30:00Z"),
            Instant.parse("2026-02-28T18:30:00Z"));
    private static final ColumnRef CITY = new ColumnRef("customers", "city");
    private static final ColumnRef ORDER_ID = new ColumnRef("orders", "order_id");

    private final LlmGateway gateway = mock(LlmGateway.class);
    private final SchemaRegistryService registry = registry();
    private final ClarificationService service = create(4);

    @AfterAll
    static void closeValidator() {
        VALIDATION.close();
    }

    @Test
    void prioritizesMetricDeduplicatesAndPreservesOtherFieldsAcrossTurns() {
        var filter = city("Pune");
        var partial = new QueryIntent(QueryOperation.RANKING, null, null, List.of("CITY"),
                List.of(filter), LAST_MONTH, null, null, 10);
        var original = analysis(partial, new AmbiguityCandidate(Field.METRIC, List.of("REVENUE", "ORDER_COUNT")));
        var first = service.start("Rank sales by city last month", original);
        assertThat(first.question().field()).isEqualTo(Field.METRIC);
        assertThat(first.question().options()).extracting(ClarificationOption::id)
                .containsExactly("metric:ORDER_COUNT", "metric:REVENUE");
        assertThat(first.ambiguities()).extracting(Ambiguity::field).containsExactly(Field.METRIC, Field.SORT_DIRECTION);
        assertThatIllegalStateException().isThrownBy(first::requireCompleteIntent);

        var second = service.select(first, "metric:REVENUE");
        assertThat(second.question().field()).isEqualTo(Field.SORT_DIRECTION);
        var invalid = service.select(second, "metric:REVENUE");
        assertThat(invalid.issue()).isEqualTo(INVALID_ANSWER);
        assertThat(invalid.intent()).isEqualTo(second.intent());

        var completed = service.reply(invalid, "Highest first");
        assertThat(completed.status()).isEqualTo(COMPLETE);
        assertThat(completed.rounds()).isEqualTo(3);
        assertThat(completed.requireCompleteIntent()).isEqualTo(new QueryIntent(QueryOperation.RANKING, null,
                "REVENUE", List.of("CITY"), List.of(filter), LAST_MONTH, null, SortDirection.DESC, 10));
        assertThat(completed.assumptions()).isEmpty();
        verifyNoInteractions(gateway);
    }

    @Test
    void asksForReferencedPeriodAndAppliesAVisibleDefaultOnlyAtCompletion() {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                LAST_MONTH, null, null, null);
        var first = service.start("List orders for the same period", analysis(intent));
        assertThat(first.ambiguities().getFirst().type()).isEqualTo(AmbiguityType.CONTEXTUAL_REFERENCE);
        assertThat(first.intent().timeRange()).isNull();
        assertThat(first.intent().limit()).isNull();

        var completed = service.reply(first, "last month");
        assertThat(completed.requireCompleteIntent().timeRange()).isEqualTo(LAST_MONTH);
        assertThat(completed.intent().limit()).isEqualTo(50);
        assertThat(completed.assumptions()).extracting(ClarificationResolution.Assumption::field).containsExactly("limit");
        verifyNoInteractions(gateway);
    }

    @Test
    void resolvesAnExplanatoryMetricReplyWithoutChangingTheQuarterRanking() {
        var previousQuarter = new TimeRange(Instant.parse("2025-09-30T18:30:00Z"),
                Instant.parse("2025-12-31T18:30:00Z"));
        var partial = new QueryIntent(QueryOperation.RANKING, null, null, List.of("CITY"),
                List.of(city("Pune")), previousQuarter, null, SortDirection.DESC, 5);
        var first = service.start("Which five cities performed best last calendar quarter?",
                analysis(partial, new AmbiguityCandidate(Field.METRIC, List.of("REVENUE", "ORDER_COUNT"))));
        var reply = "Measure the value of sales in money. The number of orders alone would miss large purchases.";
        when(gateway.generateStructured(any(), eq(ClarificationPatch.class)))
                .thenReturn(result(new ClarificationPatch("REVENUE", null, null, null)));

        var completed = service.reply(first, reply);

        assertThat(completed.requireCompleteIntent()).isEqualTo(new QueryIntent(QueryOperation.RANKING, null,
                "REVENUE", List.of("CITY"), List.of(city("Pune")), previousQuarter, null, SortDirection.DESC, 5));
        verify(gateway).generateStructured(argThat(request -> request.userInput().equals(reply)
                && request.trustedContext().contains("Active field: METRIC")), eq(ClarificationPatch.class));
    }

    @Test
    void acceptsThePreviousCalendarQuarterAsAFreeTextDateAnswer() {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                null, null, null, null);
        var first = service.start("List recent orders", analysis(intent));

        assertThat(service.reply(first, "previous calendar quarter").requireCompleteIntent().timeRange())
                .isEqualTo(new TimeRange(Instant.parse("2025-09-30T18:30:00Z"),
                        Instant.parse("2025-12-31T18:30:00Z")));
        verifyNoInteractions(gateway);
    }

    @Test
    void conflictingFilterPreservesOriginalAndValidFilterThenCompletes() {
        var intent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE", List.of(),
                List.of(city("Pune")), null, null, null, null);
        var first = service.start("Revenue with the same filters",
                analysis(intent, new AmbiguityCandidate(Field.FILTER, List.of())));
        var conflict = service.reply(first, "customers.city EQ \"Delhi\"");
        assertThat(conflict.issue()).isEqualTo(CONFLICTING_ANSWER);
        assertThat(conflict.intent().filters()).containsExactly(city("Pune"));
        var completed = service.reply(conflict, "orders.status EQ \"COMPLETED\"");
        assertThat(completed.requireCompleteIntent().filters()).hasSize(2);
        assertThat(completed.intent().filters().getFirst()).isEqualTo(city("Pune"));
        verifyNoInteractions(gateway);
    }

    @Test
    void oneScopedModelCallPerFreeTextAnswerRejectsUnrelatedPatch() {
        var intent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE", List.of(),
                List.of(), null, null, null, null);
        var question = service.start("Revenue for selected customers", analysis(intent));
        var filter = new ClarificationPatch.Filter("customers.city", FilterOperator.EQ,
                List.of(TextNode.valueOf("Pune")));
        when(gateway.generateStructured(any(), eq(ClarificationPatch.class)))
                .thenReturn(result(new ClarificationPatch(null, null, filter, 10)))
                .thenReturn(result(new ClarificationPatch(null, null, filter, null)));

        var invalid = service.reply(question, "Only buyers who live in Pune");
        assertThat(invalid.issue()).isEqualTo(INVALID_ANSWER);
        assertThat(invalid.intent().filters()).isEmpty();
        var completed = service.reply(invalid, "Buyers based in Pune");
        assertThat(completed.requireCompleteIntent().filters()).containsExactly(city("Pune"));
        assertThat(completed.intent().limit()).isNull();
        verify(gateway, times(2)).generateStructured(argThat(request ->
                request.template() == LlmRequest.Template.CLARIFICATION_RESOLUTION_V1
                        && request.trustedContext().contains("Active field: FILTER")
                        && !request.trustedContext().contains(request.userInput())), eq(ClarificationPatch.class));
    }

    @Test
    void stopsAfterFourSubmissionsAndRejectsUnsupportedRequests() {
        var first = service.start("List records", analysis(new QueryIntent(QueryOperation.LIST, null, null,
                List.of(), List.of(), null, null, null, null)));
        var state = first;
        for (int i = 0; i < 4; i++) {
            state = service.select(state, "entity:private_users");
        }
        assertThat(state.status()).isEqualTo(EXHAUSTED);
        assertThat(state.rounds()).isEqualTo(4);
        assertThat(service.reply(state, "Orders")).isSameAs(state);
        assertThatIllegalStateException().isThrownBy(state::requireCompleteIntent);

        var unsupported = new IntentAnalysis(IntentAnalysis.Status.UNSUPPORTED, null, List.of(),
                IntentAnalysis.UnsupportedReason.OUT_OF_SCOPE);
        assertThat(service.start("Delete orders", unsupported).status()).isEqualTo(UNSUPPORTED);
        verifyNoInteractions(gateway);
    }

    @Test
    void comparisonOptionsExcludeTheAlreadySelectedPeriod() {
        var intent = new QueryIntent(QueryOperation.COMPARISON, null, "REVENUE", List.of(), List.of(),
                LAST_MONTH, null, null, null);
        var first = service.start("Compare revenue last month", analysis(intent));
        assertThat(first.question().field()).isEqualTo(Field.COMPARISON_TIME_RANGE);
        assertThat(first.question().options()).extracting(ClarificationOption::id)
                .doesNotContain("comparison_time_range:LAST_MONTH").contains("comparison_time_range:THIS_MONTH");
        var completed = service.select(first, "comparison_time_range:THIS_MONTH");
        assertThat(completed.requireCompleteIntent().timeRange()).isEqualTo(LAST_MONTH);
        assertThat(completed.intent().comparisonTimeRange().startInclusive()).isEqualTo(LAST_MONTH.endExclusive());
    }

    @Test
    void allowsCompatibleNumericBoundsAndRejectsAnEmptyRange() {
        var lower = new QueryFilter(ORDER_ID, FilterOperator.GTE,
                List.of(new QueryFilter.Number(java.math.BigDecimal.TEN)));
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(),
                List.of(lower), null, null, null, 10);
        var first = service.start("List orders with another filter",
                analysis(intent, new AmbiguityCandidate(Field.FILTER, List.of())));
        var rejected = service.reply(first, "orders.order_id LT 10");
        assertThat(rejected.issue()).isEqualTo(CONFLICTING_ANSWER);
        assertThat(rejected.intent()).isEqualTo(intent);
        assertThat(service.reply(rejected, "orders.order_id LTE 20").requireCompleteIntent().filters()).hasSize(2);
        verifyNoInteractions(gateway);
    }

    @Test
    void confirmsEquivalentNumericInFilterWithoutDuplicatingIt() {
        var filter = new QueryFilter(ORDER_ID, FilterOperator.IN,
                List.of(new QueryFilter.Number(new java.math.BigDecimal("10.0")),
                        new QueryFilter.Number(java.math.BigDecimal.ONE)));
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(),
                List.of(filter), null, null, null, 10);
        var first = service.start("List orders with the same filter", analysis(intent));

        var completed = service.reply(first, "orders.order_id IN [1, 10, 10]");

        assertThat(completed.requireCompleteIntent().filters()).containsExactly(filter);
        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsWrongFilterValueShapeAndDistinguishesProviderOutage() {
        var intent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE",
                List.of(), List.of(), null, null, null, null);
        var first = service.start("Revenue for selected customers", analysis(intent));
        var invalid = service.reply(first, "customers.city EQ [\"Pune\"]");
        assertThat(invalid.issue()).isEqualTo(INVALID_ANSWER);
        verifyNoInteractions(gateway);

        var unavailable = mock(LlmException.class);
        when(unavailable.reason()).thenReturn(LlmException.Reason.TIMEOUT);
        when(gateway.generateStructured(any(), eq(ClarificationPatch.class))).thenThrow(unavailable);
        var failed = service.reply(invalid, "Only buyers who live in Pune");
        assertThat(failed.issue()).isEqualTo(PROVIDER_UNAVAILABLE);
        assertThat(failed.intent()).isEqualTo(intent);
        assertThat(failed.rounds()).isEqualTo(invalid.rounds());
        for (int retry = 0; retry < 4; retry++) {
            failed = service.reply(failed, "Only buyers who live in Pune");
            assertThat(failed.status()).isEqualTo(QUESTION);
            assertThat(failed.rounds()).isEqualTo(invalid.rounds());
        }
    }

    private ClarificationService create(int rounds) {
        var strategies = new AmbiguityDetectors();
        var validator = VALIDATION.getValidator();
        return new ClarificationService(List.of(strategies.metricDetector(), strategies.entityDetector(),
                strategies.temporalDetector(), strategies.filterDetector(), strategies.comparisonDetector(),
                strategies.aggregationDetector(), strategies.semanticDetector(), strategies.contextualReferenceDetector()),
                new ClarificationPolicy(rounds, 100), new ClarificationOptions(registry),
                new ClarificationAnswerResolver(gateway, registry, new ObjectMapper()),
                new IntentExtractionService(gateway, registry, validator, CLOCK, 100), registry, validator, CLOCK);
    }

    private static SchemaRegistryService registry() {
        var registry = mock(SchemaRegistryService.class);
        var columns = Map.of(
                CITY, new Column("city", DataType.TEXT, null, null, false),
                ORDER_ID, new Column("order_id", DataType.BIGINT, null, null, false),
                new ColumnRef("orders", "order_date"), new Column("order_date", DataType.TIMESTAMPTZ, null, null, false),
                new ColumnRef("orders", "status"), new Column("status", DataType.VARCHAR, null, null, false));
        when(registry.schema()).thenReturn(new AnalyticsSchema(Map.of(
                "orders", new Table("orders", Map.of("status", columns.get(new ColumnRef("orders", "status"))),
                        List.of("order_id")),
                "customers", new Table("customers", Map.of("city", columns.get(CITY)), List.of("customer_id"))), List.of()));
        when(registry.metrics()).thenReturn(Map.of("REVENUE", metric("REVENUE"), "ORDER_COUNT", metric("ORDER_COUNT")));
        when(registry.dimensions()).thenReturn(Map.of("CITY", new Dimension("CITY", DimensionKind.FIELD, CITY, null)));
        when(registry.resolveColumn(any(), any())).thenAnswer(call -> {
            var column = columns.get(call.getArgument(1));
            if (column == null) {
                throw new IllegalArgumentException();
            }
            return column;
        });
        when(registry.businessTimezone()).thenReturn(ZONE);
        when(registry.fiscalYearStartMonth()).thenReturn(java.time.Month.FEBRUARY);
        when(registry.link("money")).thenReturn(List.of(new SynonymMatch("money", Set.of("REVENUE"), Set.of())));
        return registry;
    }

    private static Metric metric(String id) {
        return new Metric(id, "orders", Calculation.SUM, List.of(), List.of(), Set.of("CITY"));
    }

    private static QueryFilter city(String name) {
        return new QueryFilter(CITY, FilterOperator.EQ, List.of(new QueryFilter.Text(name)));
    }

    private static IntentAnalysis analysis(QueryIntent intent, AmbiguityCandidate... candidates) {
        return new IntentAnalysis(candidates.length == 0 ? IntentAnalysis.Status.CLEAR : IntentAnalysis.Status.AMBIGUOUS,
                intent, List.of(candidates), null);
    }

    private static LlmResult<ClarificationPatch> result(ClarificationPatch patch) {
        return new LlmResult<>(patch, "mock", null, new LlmResult.Usage(null, null, null));
    }
}

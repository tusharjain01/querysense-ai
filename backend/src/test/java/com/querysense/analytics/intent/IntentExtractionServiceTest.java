package com.querysense.analytics.intent;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import com.querysense.llm.LlmResult;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IntentExtractionServiceTest {
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-01T20:00:00Z"), ZoneId.of("UTC"));
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    record Fixture(String question, String expected, IntentProposal proposal) {
        @Override
        public String toString() {
            return question;
        }
    }

    private final LlmGateway gateway = mock(LlmGateway.class);
    private final SchemaRegistryService registry = registry();
    private final IntentExtractionService service = new IntentExtractionService(
            gateway, registry, VALIDATION.getValidator(), CLOCK, 100);

    @AfterAll
    static void closeValidation() {
        VALIDATION.close();
    }

    static Stream<Fixture> fixtures() throws IOException {
        try (var input = IntentExtractionServiceTest.class.getResourceAsStream("/intent/cases.json")) {
            return StreamSupport.stream(JSON.readTree(input).spliterator(), false)
                    .map(node -> JSON.convertValue(node, Fixture.class));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void classifiesStructuredModelOutput(Fixture fixture) {
        respond(fixture.proposal());
        if (fixture.question().toLowerCase(java.util.Locale.ROOT).contains("sales")) {
            when(registry.link(fixture.question())).thenReturn(List.of(new SynonymMatch("sales",
                    Set.of(fixture.question().equals("Sales") ? "REVENUE" : "PRODUCT_REVENUE", "UNITS_SOLD"), Set.of())));
        }
        if (fixture.expected().equals("MALFORMED")) {
            assertThatExceptionOfType(ApiException.class).isThrownBy(() -> service.extract(fixture.question()))
                    .satisfies(error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_INTENT));
        } else {
            var analysis = service.extract(fixture.question());
            assertThat(analysis.status().name()).isEqualTo(fixture.expected());
            if (analysis.status() == IntentAnalysis.Status.UNSUPPORTED) {
                assertThat(analysis.intent()).isNull();
                assertThat(analysis.unsupportedReason()).isNotNull();
            } else if (analysis.status() == IntentAnalysis.Status.AMBIGUOUS) {
                assertThat(analysis.ambiguities()).isNotEmpty();
                if (fixture.question().equals("Sales")) {
                    assertThat(analysis.intent().metric()).isNull();
                    assertThat(analysis.ambiguities()).containsExactly(new AmbiguityCandidate(
                            AmbiguityCandidate.Field.METRIC, List.of("REVENUE", "UNITS_SOLD")));
                }
            } else {
                assertThat(analysis.intent().operation()).isEqualTo(fixture.proposal().operation());
                assertThat(analysis.ambiguities()).isEmpty();
            }
        }
    }

    @Test
    void keepsUserInputOutOfTrustedContextAndRejectsBlankInputBeforeCallingModel() {
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> service.extract("  "));
        verifyNoInteractions(gateway);
        var proposal = new IntentProposal(false, null, null, null, null, null, null, null, null, null, null);
        respond(proposal);
        service.extract("synthetic private input");
        var captor = ArgumentCaptor.forClass(LlmRequest.class);
        verify(gateway).generateStructured(captor.capture(), eq(IntentProposal.class));
        assertThat(captor.getValue().template()).isEqualTo(LlmRequest.Template.INTENT_EXTRACTION_V1);
        assertThat(captor.getValue().trustedContext()).contains("REVENUE", "orders")
                .doesNotContain("synthetic private input", "email");
        assertThat(captor.getValue().userInput()).isEqualTo("synthetic private input");
    }

    @Test
    void resolvesCalendarBoundariesAcrossMidnightLeapYearAndDst() {
        var lastWeek = new IntentProposal.Period(IntentProposal.PeriodKind.LAST_WEEK, null, null, null);
        assertThat(IntentTimeResolver.resolve(lastWeek, INDIA, CLOCK.instant().atZone(INDIA).toLocalDate())).isEqualTo(
                new TimeRange(Instant.parse("2026-02-22T18:30:00Z"), Instant.parse("2026-03-01T18:30:00Z")));
        var leapDay = new IntentProposal.Period(IntentProposal.PeriodKind.ABSOLUTE, "2024-02-29", "2024-03-01", null);
        assertThat(IntentTimeResolver.resolve(leapDay, INDIA, CLOCK.instant().atZone(INDIA).toLocalDate()).startInclusive())
                .isEqualTo(Instant.parse("2024-02-28T18:30:00Z"));
        var dst = new IntentProposal.Period(IntentProposal.PeriodKind.ABSOLUTE, "2026-03-08", "2026-03-09", null);
        var range = IntentTimeResolver.resolve(dst, NEW_YORK, CLOCK.instant().atZone(NEW_YORK).toLocalDate());
        assertThat(Duration.between(range.startInclusive(), range.endExclusive())).isEqualTo(Duration.ofHours(23));
    }

    @Test
    void resolvesBothCalendarQuartersAcrossTheBusinessTimezoneYearBoundary() {
        var at = Instant.parse("2026-12-31T18:30:00Z");
        assertThat(IntentTimeResolver.resolve("LAST_QUARTER", null, null, null, INDIA, at)).isEqualTo(
                new TimeRange(Instant.parse("2026-09-30T18:30:00Z"), Instant.parse("2026-12-31T18:30:00Z")));
        assertThat(IntentTimeResolver.resolve("THIS_QUARTER", null, null, null, INDIA, at)).isEqualTo(
                new TimeRange(Instant.parse("2026-12-31T18:30:00Z"), Instant.parse("2027-03-31T18:30:00Z")));
    }

    @Test
    void resolvesFiscalQuartersUsingTheConfiguredStartMonth() {
        var at = Instant.parse("2026-01-15T00:00:00Z");
        var start = java.time.Month.FEBRUARY;
        assertThat(IntentTimeResolver.resolve("LAST_FISCAL_QUARTER", null, null, null, INDIA, at, start))
                .isEqualTo(new TimeRange(Instant.parse("2025-07-31T18:30:00Z"), Instant.parse("2025-10-31T18:30:00Z")));
        assertThat(IntentTimeResolver.resolve("THIS_FISCAL_QUARTER", null, null, null, INDIA, at, start))
                .isEqualTo(new TimeRange(Instant.parse("2025-10-31T18:30:00Z"), Instant.parse("2026-01-31T18:30:00Z")));
    }

    @Test
    void anchorsRelativeDatesBeforeTheGatewayCall() {
        var clock = mock(Clock.class);
        var beforeMidnight = Instant.parse("2026-03-01T18:29:59Z");
        when(clock.instant()).thenReturn(beforeMidnight, beforeMidnight.plusSeconds(2));
        var extraction = new IntentExtractionService(gateway, registry, VALIDATION.getValidator(), clock, 100);
        var request = new IntentProposal(true, QueryOperation.AGGREGATION, null, "REVENUE", null, null,
                new IntentProposal.Period(IntentProposal.PeriodKind.TODAY, null, null, null), null, null, null, null);
        when(gateway.generateStructured(any(LlmRequest.class), eq(IntentProposal.class))).thenAnswer(invocation -> {
            verify(clock).instant();
            return new LlmResult<>(request, "mock", null, new LlmResult.Usage(null, null, null));
        });

        assertThat(extraction.extract("Today's revenue").intent().timeRange().startInclusive())
                .isEqualTo(Instant.parse("2026-02-28T18:30:00Z"));
    }

    @Test
    void retainsOnlyMetricCandidatesThatSupportSelectedDimensions() {
        respond(new IntentProposal(true, QueryOperation.AGGREGATION, null, null, List.of("PRODUCT"), null,
                null, null, null, null, List.of(new IntentProposal.Ambiguity(
                AmbiguityCandidate.Field.METRIC, List.of("REVENUE", "UNITS_SOLD")))));

        assertThat(service.extract("Metric by product").ambiguities()).containsExactly(
                new AmbiguityCandidate(AmbiguityCandidate.Field.METRIC, List.of("UNITS_SOLD")));
    }

    @Test
    void rejectsSortDirectionWithoutRanking() {
        respond(new IntentProposal(true, QueryOperation.LIST, "orders", null, null, null, null, null,
                SortDirection.ASC, null, null));
        assertThat(service.extract("List orders ascending").unsupportedReason())
                .isEqualTo(IntentAnalysis.UnsupportedReason.INCOMPATIBLE_SELECTION);
    }

    @Test
    void asksForTheOperationOnGenericAnalyticsRequestsWithoutCallingTheModel() {
        var result = service.extract("  Show analytics. ");

        assertThat(result.status()).isEqualTo(IntentAnalysis.Status.AMBIGUOUS);
        assertThat(result.intent().operation()).isNull();
        assertThat(result.ambiguities()).extracting(AmbiguityCandidate::field)
                .containsExactly(AmbiguityCandidate.Field.OPERATION);
        verifyNoInteractions(gateway);
    }

    @Test
    void recognizesAnExplicitRecentOrderLimitWithoutModelInference() {
        var result = service.extract("List the 3 most recent orders.");
        assertThat(result.status()).isEqualTo(IntentAnalysis.Status.CLEAR);
        assertThat(result.intent().recentOrderList()).isTrue();
        assertThat(result.intent().limit()).isEqualTo(3);
        verifyNoInteractions(gateway);
    }

    private void respond(IntentProposal proposal) {
        when(gateway.generateStructured(any(LlmRequest.class), eq(IntentProposal.class)))
                .thenReturn(new LlmResult<>(proposal, "mock", null, new LlmResult.Usage(null, null, null)));
    }

    private static SchemaRegistryService registry() {
        var registry = mock(SchemaRegistryService.class);
        var tables = Map.of(
                "orders", table("orders", column("order_id", DataType.BIGINT), column("order_date", DataType.TIMESTAMPTZ),
                        column("status", DataType.VARCHAR), new Column("total_amount", DataType.NUMERIC, 14, 2, false)),
                "order_items", table("order_items", column("quantity", DataType.INTEGER)),
                "customers", table("customers", column("city", DataType.TEXT), column("state", DataType.TEXT)),
                "products", table("products", column("product_id", DataType.BIGINT), column("price", DataType.NUMERIC)),
                "categories", table("categories"));
        when(registry.schema()).thenReturn(new AnalyticsSchema(tables, List.of()));
        when(registry.businessTimezone()).thenReturn(INDIA);
        when(registry.metrics()).thenReturn(Map.of(
                "REVENUE", metric("REVENUE", "orders"),
                "PRODUCT_REVENUE", metric("PRODUCT_REVENUE", "order_items"),
                "GROSS_PROFIT", metric("GROSS_PROFIT", "order_items"),
                "ORDER_COUNT", metric("ORDER_COUNT", "orders"),
                "UNITS_SOLD", metric("UNITS_SOLD", "order_items"),
                "AVG_ORDER_VALUE", metric("AVG_ORDER_VALUE", "orders")));
        when(registry.dimensions()).thenReturn(Map.of(
                "CITY", new Dimension("CITY", DimensionKind.FIELD, new ColumnRef("customers", "city"), null),
                "STATE", new Dimension("STATE", DimensionKind.FIELD, new ColumnRef("customers", "state"), null),
                "MONTH", new Dimension("MONTH", DimensionKind.MONTH, new ColumnRef("orders", "order_date"), null),
                "CATEGORY", new Dimension("CATEGORY", DimensionKind.FIELD, new ColumnRef("categories", "name"), null),
                "PRODUCT", new Dimension("PRODUCT", DimensionKind.FIELD, new ColumnRef("products", "name"), null)));
        when(registry.resolve(eq("REVENUE"), eq(Set.of("PRODUCT")))).thenThrow(new IllegalArgumentException());
        when(registry.resolveColumn(any(), any(ColumnRef.class))).thenAnswer(invocation -> {
            String grain = invocation.getArgument(0);
            ColumnRef ref = invocation.getArgument(1);
            var table = tables.get(ref.table());
            var column = table == null ? null : table.columns().get(ref.column());
            if (column == null || (grain.equals("orders") && ref.table().equals("products"))
                    || (grain.equals("products") && ref.table().equals("orders"))) {
                throw new IllegalArgumentException();
            }
            return column;
        });
        when(registry.promptContext(any())).thenReturn("");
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

    private static Metric metric(String id, String grain) {
        var dimensions = grain.equals("orders") ? Set.of("CITY", "STATE", "MONTH")
                : Set.of("CITY", "STATE", "MONTH", "CATEGORY", "PRODUCT");
        return new Metric(id, grain, Calculation.SUM, List.of(), List.of(), dimensions);
    }
}

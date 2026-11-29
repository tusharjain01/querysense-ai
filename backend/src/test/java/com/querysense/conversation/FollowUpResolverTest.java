package com.querysense.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.querysense.analytics.intent.AmbiguityCandidate;
import com.querysense.analytics.intent.FilterOperator;
import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.QueryFilter;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.SortDirection;
import com.querysense.analytics.intent.TimeRange;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FollowUpResolverTest {
    private static final TimeRange JAN = new TimeRange(
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-02-01T00:00:00Z"));
    private static final TimeRange FEB = new TimeRange(
            Instant.parse("2026-02-01T00:00:00Z"),
            Instant.parse("2026-03-01T00:00:00Z"));

    @Test
    void preservesUnrelatedFieldsWhenChangingDateRangeAndLimit() {
        var previous = new QueryIntent(
                QueryOperation.RANKING, null, "REVENUE", List.of("CATEGORY"),
                List.of(new QueryFilter(new ColumnRef("customers", "city"),
                        FilterOperator.EQ, List.of(new QueryFilter.Text("Pune")))),
                JAN, null, SortDirection.DESC, 10);

        var followUp = new QueryIntent(
                null, null, null, List.of(), List.of(),
                FEB, null, null, 5);

        var resolved = FollowUpResolver.resolve(previous,
                new IntentAnalysis(IntentAnalysis.Status.CLEAR, followUp, List.of(), null),
                null);

        assertThat(resolved.intent().operation()).isEqualTo(QueryOperation.RANKING);
        assertThat(resolved.intent().metric()).isEqualTo("REVENUE");
        assertThat(resolved.intent().dimensions()).containsExactly("CATEGORY");
        assertThat(resolved.intent().filters()).hasSize(1);
        assertThat(resolved.intent().timeRange()).isEqualTo(FEB);
        assertThat(resolved.intent().sortDirection()).isEqualTo(SortDirection.DESC);
        assertThat(resolved.intent().limit()).isEqualTo(5);
    }

    @Test
    void keepsAnUnspecifiedRequestOpenForClarificationAfterAnEarlierQuery() {
        var previous = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                null, null, SortDirection.DESC, 3);
        var current = new IntentAnalysis(IntentAnalysis.Status.AMBIGUOUS,
                new QueryIntent(null, null, null, List.of(), List.of(), null, null, null, null),
                List.of(new AmbiguityCandidate(AmbiguityCandidate.Field.OPERATION, List.of())), null);

        assertThat(FollowUpResolver.resolve(previous, current, null)).isSameAs(current);
    }

    @Test
    void overridesSameColumnFilterAndKeepsOtherFilters() {
        var cityFilter = new QueryFilter(new ColumnRef("customers", "city"),
                FilterOperator.EQ, List.of(new QueryFilter.Text("Pune")));
        var statusFilter = new QueryFilter(new ColumnRef("orders", "status"),
                FilterOperator.EQ, List.of(new QueryFilter.Text("COMPLETED")));
        var previous = new QueryIntent(
                QueryOperation.AGGREGATION, null, "REVENUE", List.of(),
                List.of(cityFilter, statusFilter), JAN, null, null, null);

        var newCityFilter = new QueryFilter(new ColumnRef("customers", "city"),
                FilterOperator.EQ, List.of(new QueryFilter.Text("Mumbai")));
        var followUp = new QueryIntent(
                null, null, null, List.of(), List.of(newCityFilter),
                null, null, null, null);

        var resolved = FollowUpResolver.resolve(previous,
                new IntentAnalysis(IntentAnalysis.Status.CLEAR, followUp, List.of(), null),
                null);

        assertThat(resolved.intent().filters()).containsExactlyInAnyOrder(newCityFilter, statusFilter);
        assertThat(resolved.intent().timeRange()).isEqualTo(JAN);
        assertThat(resolved.intent().metric()).isEqualTo("REVENUE");
    }

    @Test
    void treatsDifferentEntityOrListSwitchAsNewQuestion() {
        var previous = new QueryIntent(
                QueryOperation.AGGREGATION, "orders", "REVENUE", List.of(),
                List.of(), JAN, null, null, null);

        var listCustomers = new QueryIntent(
                QueryOperation.LIST, "customers", null, List.of(),
                List.of(), null, null, null, 20);

        var resolved = FollowUpResolver.resolve(previous,
                new IntentAnalysis(IntentAnalysis.Status.CLEAR, listCustomers, List.of(), null),
                null);

        assertThat(resolved.intent()).isEqualTo(listCustomers);
    }

    @Test
    void clearsSortDirectionWhenRefinementSwitchesAwayFromRanking() {
        var previous = new QueryIntent(
                QueryOperation.RANKING, null, "REVENUE", List.of("CATEGORY"),
                List.of(), JAN, null, SortDirection.DESC, 10);

        var followUp = new QueryIntent(
                QueryOperation.AGGREGATION, null, null, List.of(),
                List.of(), null, null, null, null);

        var resolved = FollowUpResolver.resolve(previous,
                new IntentAnalysis(IntentAnalysis.Status.CLEAR, followUp, List.of(), null),
                null);

        assertThat(resolved.intent().operation()).isEqualTo(QueryOperation.AGGREGATION);
        assertThat(resolved.intent().sortDirection()).isNull();
    }

    @Test
    void roundTripsQueryIntentWithTypedFiltersThroughJackson() throws Exception {
        var mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var intent = new QueryIntent(
                QueryOperation.RANKING, null, "REVENUE", List.of("CATEGORY"),
                List.of(
                        new QueryFilter(new ColumnRef("customers", "city"),
                                FilterOperator.EQ, List.of(new QueryFilter.Text("Pune"))),
                        new QueryFilter(new ColumnRef("orders", "total_amount"),
                                FilterOperator.GTE, List.of(new QueryFilter.Number(new BigDecimal("100.50"))))),
                JAN, null, SortDirection.DESC, 10);

        String json = mapper.writeValueAsString(intent);
        var restored = mapper.readValue(json, QueryIntent.class);
        assertThat(restored).usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(intent);
    }
}

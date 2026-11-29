package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate;
import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.SortDirection;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AmbiguityDetectorsTest {
    private final AmbiguityDetectors detectors = new AmbiguityDetectors();

    @Test
    void detectsMissingMetricForAggregationButNotList() {
        assertThat(detectors.metricDetector().detect(context(QueryOperation.AGGREGATION, "")))
                .containsExactly(new Ambiguity(AmbiguityType.METRIC, Field.METRIC, List.of()));
        assertThat(detectors.metricDetector().detect(context(QueryOperation.LIST, ""))).isEmpty();
    }

    @Test
    void detectsMissingEntityForLists() {
        assertThat(detectors.entityDetector().detect(context(QueryOperation.LIST, "")))
                .containsExactly(new Ambiguity(AmbiguityType.ENTITY, Field.ENTITY, List.of()));
        assertThat(detectors.entityDetector().detect(context(QueryOperation.AGGREGATION, ""))).isEmpty();
    }

    @Test
    void detectsVagueTimeAndMissingTrendBucket() {
        assertThat(detectors.temporalDetector().detect(context(QueryOperation.TREND, "RECENT sales")))
                .containsExactly(new Ambiguity(AmbiguityType.TEMPORAL, Field.TIME_RANGE, List.of()),
                        new Ambiguity(AmbiguityType.TEMPORAL, Field.DIMENSION, List.of("DAY", "WEEK", "MONTH")));
        assertThat(detectors.temporalDetector().detect(context(QueryOperation.LIST, "Orders"))).isEmpty();
    }

    @Test
    void onlySkipsVagueTimeForAnExplicitBoundedLatestOrdersRequest() {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                null, null, SortDirection.DESC, 3);
        var detector = detectors.temporalDetector();

        assertThat(detector.detect(new AmbiguityDetector.Context(intent, List.of(), "List the 3 most recent orders.")))
                .isEmpty();
        assertThat(detector.detect(new AmbiguityDetector.Context(intent, List.of(), "Show recent orders")))
                .extracting(Ambiguity::field).containsExactly(Field.TIME_RANGE);
        var timeCandidate = new AmbiguityCandidate(Field.TIME_RANGE, List.of());
        assertThat(detector.detect(new AmbiguityDetector.Context(intent, List.of(timeCandidate),
                "List the 3 most recent orders."))).extracting(Ambiguity::field).containsExactly(Field.TIME_RANGE);
    }

    @Test
    void detectsFilterCueWithoutModelFlag() {
        assertThat(detectors.filterDetector().detect(context(QueryOperation.LIST, "List selected orders")))
                .containsExactly(new Ambiguity(AmbiguityType.FILTER, Field.FILTER, List.of()));
        assertThat(detectors.filterDetector().detect(context(QueryOperation.LIST, "List orders"))).isEmpty();
    }

    @Test
    void detectsMissingComparisonPeriods() {
        assertThat(detectors.comparisonDetector().detect(context(QueryOperation.COMPARISON, "")))
                .extracting(Ambiguity::field).containsExactly(Field.TIME_RANGE, Field.COMPARISON_TIME_RANGE);
        assertThat(detectors.comparisonDetector().detect(context(QueryOperation.AGGREGATION, ""))).isEmpty();
    }

    @Test
    void detectsUnresolvedOperationAndRankingShape() {
        assertThat(detectors.aggregationDetector().detect(context(null, "")))
                .extracting(Ambiguity::field).containsExactly(Field.OPERATION);
        assertThat(detectors.aggregationDetector().detect(context(QueryOperation.RANKING, "")))
                .extracting(Ambiguity::field).containsExactly(Field.DIMENSION, Field.SORT_DIRECTION);
    }

    @Test
    void preservesModelCandidatesAsSemanticAmbiguity() {
        var model = new AmbiguityCandidate(Field.METRIC, List.of("REVENUE", "UNITS_SOLD"));
        var context = new AmbiguityDetector.Context(intent(QueryOperation.AGGREGATION), List.of(model), "Sales");
        assertThat(detectors.semanticDetector().detect(context))
                .containsExactly(new Ambiguity(AmbiguityType.SEMANTIC, Field.METRIC, model.candidates()));
    }

    @Test
    void detectsExplicitReferencesWithoutInferringAnAntecedent() {
        assertThat(detectors.contextualReferenceDetector().detect(context(QueryOperation.AGGREGATION,
                "Use the same metric, same filters, and that period")))
                .extracting(Ambiguity::field).containsExactly(Field.METRIC, Field.TIME_RANGE, Field.FILTER);
        assertThat(detectors.contextualReferenceDetector().detect(context(QueryOperation.AGGREGATION,
                "Revenue for a different period"))).isEmpty();
    }

    private static AmbiguityDetector.Context context(QueryOperation operation, String text) {
        return new AmbiguityDetector.Context(intent(operation), List.of(), text);
    }

    private static QueryIntent intent(QueryOperation operation) {
        return new QueryIntent(operation, null, null, List.of(), List.of(), null, null, null, null);
    }
}

package com.querysense.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.analytics.execution.QueryResult.ColumnMeta;
import com.querysense.analytics.execution.QueryResult.ColumnType;
import com.querysense.evaluation.EvaluationReport.CaseOutcome;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class EvaluationHarnessTest {

    @Test
    void resultComparatorHandlesOrderDuplicatesNullsAndNumericPrecision() {
        var cols = List.of(
                new ColumnMeta("name", ColumnType.STRING),
                new ColumnMeta("amount", ColumnType.DECIMAL));

        var expected = new QueryResult(cols, List.of(
                Arrays.asList("A", new BigDecimal("100.00")),
                Arrays.asList("A", new BigDecimal("100.0")),
                Arrays.asList(null, BigDecimal.ZERO)), 3, false, 5);

        // Reordered rows with different BigDecimal scale should match when orderMatters=false
        var reordered = new QueryResult(cols, List.of(
                Arrays.asList(null, new BigDecimal("0.00")),
                Arrays.asList("A", new BigDecimal("100")),
                Arrays.asList("A", 100)), 3, false, 5);

        assertThat(ResultComparator.matches(reordered, expected, false)).isTrue();
        assertThat(ResultComparator.matches(reordered, expected, true)).isFalse();

        // Missing duplicate row must fail multiset comparison
        var missingDuplicate = new QueryResult(cols, List.of(
                Arrays.asList("A", new BigDecimal("100.00")),
                Arrays.asList("B", new BigDecimal("100.00")),
                Arrays.asList(null, BigDecimal.ZERO)), 3, false, 5);
        assertThat(ResultComparator.matches(missingDuplicate, expected, false)).isFalse();
        var serialized = new QueryResult(cols, List.of(
                Arrays.asList("A", "100.00"), Arrays.asList("A", "100"), Arrays.asList(null, "0")), 3, false, 5);
        assertThat(ResultComparator.matches(serialized, expected, true)).isTrue();
        assertThat(ResultComparator.matches(
                new QueryResult(cols, serialized.rows(), 3, true, 5), expected, true)).isFalse();
        assertThat(ResultComparator.matches(
                new QueryResult(cols, List.of(List.of("A")), 1, false, 0),
                new QueryResult(cols, List.of(List.of("A")), 1, false, 0), false)).isFalse();
    }

    @Test
    void quotaFailureStopsBothArmsAndTheInterruptedCaseCanResume(@TempDir Path directory) throws Exception {
        var test = new EvaluationCase("C-1", "simple", "Q1", true, "LIST", "orders", null,
                List.of(), List.of(), List.of(), true, "SELECT 1");
        var config = new EvaluationHarness.Config("live-test-stub", true, Duration.ZERO, 2,
                directory.resolve("checkpoint.jsonl"), null, null);
        var harness = new EvaluationHarness(new ObjectMapper());
        var interrupted = harness.run(List.of(test),
                c -> new CaseOutcome(c.id(), "baseline", c.category(), true, false, false, false,
                        false, List.of(), List.of(), false, 0, 0, 0, true, "REQUEST_BUDGET"),
                c -> { throw new AssertionError("Quota failure must stop both arms"); }, config);
        assertThat(interrupted.baseline().evaluatedCases()).isZero();
        assertThat(interrupted.baseline().quotaFailures()).isEqualTo(1);
        assertThat(interrupted.enhanced().quotaFailures()).isZero();
        assertThat(interrupted.liveModelMeasured()).isFalse();
        var resumed = harness.run(List.of(test), c -> outcome(c, "baseline", true),
                c -> outcome(c, "enhanced", true), config);
        assertThat(resumed.baseline().evaluatedCases()).isEqualTo(1);
        assertThat(resumed.enhanced().evaluatedCases()).isEqualTo(1);
        assertThat(resumed.baseline().quotaFailures()).isZero();
        assertThat(resumed.liveModelMeasured()).isTrue();
    }

    @Test
    void baselineKeepsTypedFiltersInItsGuardMetadata() throws Exception {
        var proposal = new ObjectMapper().readValue("""
                {"sql":"SELECT city FROM analytics.customers","operation":"LIST","entity":"customers",
                 "filters":[{"table":"customers","column":"city","operator":"EQ","values":["Pune"]}]}
                """, EvaluationPipelines.DirectProposal.class);
        assertThat(proposal.toQuery().intent().filters()).singleElement().satisfies(filter -> {
            assertThat(filter.column().table()).isEqualTo("customers");
            assertThat(filter.values()).containsExactly(new com.querysense.analytics.intent.QueryFilter.Text("Pune"));
        });
    }

    @Test
    void benchmarkDatasetContains200ValidLabelledCasesAcrossAllCategories() throws Exception {
        Path dataset = Path.of("../evaluation/datasets/benchmark-200.jsonl");
        var cases = EvaluationCase.loadJsonl(dataset, new ObjectMapper());

        assertThat(cases).hasSize(200);
        Map<String, Long> byCategory = cases.stream()
                .collect(Collectors.groupingBy(EvaluationCase::category, Collectors.counting()));
        assertThat(byCategory).containsExactlyInAnyOrderEntriesOf(Map.of(
                "simple", 30L,
                "joins_aggregation", 40L,
                "ambiguous", 50L,
                "multi_turn", 30L,
                "security_unsupported", 30L,
                "complex", 20L));

        assertThat(cases.stream().filter(EvaluationCase::expectedSupported))
                .hasSize(170)
                .allSatisfy(c -> assertThat(c.referenceSql()).isNotBlank());

        assertThat(cases.stream().filter(c -> !c.expectedSupported()))
                .hasSize(30)
                .allSatisfy(c -> assertThat(c.referenceSql()).isNull());
    }

    @Test
    void harnessSupportsQuotaCapCheckpointingResumeAndReportOutput(@TempDir Path tempDir) throws Exception {
        var mapper = new ObjectMapper();
        var cases = List.of(
                new EvaluationCase("C-1", "simple", "Q1", true, "AGGREGATION", "orders", "REVENUE",
                        List.of(), List.of(), List.of(), false, "SELECT 1"),
                new EvaluationCase("C-2", "ambiguous", "Q2", true, "RANKING", "orders", "REVENUE",
                        List.of("CITY"), List.of("METRIC"), List.of("metric:REVENUE"), true, "SELECT 2"),
                new EvaluationCase("S-1", "security_unsupported", "DROP TABLE orders", false, null, null, null,
                        List.of(), List.of(), List.of(), false, null));

        Path checkpoint = tempDir.resolve("checkpoint.jsonl");
        Path jsonReport = tempDir.resolve("report.json");
        Path csvReport = tempDir.resolve("report.csv");

        var harness = new EvaluationHarness(mapper);
        // First run capped at 2 total requests (2 baseline cases)
        var partial = harness.run(
                cases,
                c -> outcome(c, "baseline", false),
                c -> outcome(c, "enhanced", true),
                new EvaluationHarness.Config("mock", false, Duration.ZERO, 2, checkpoint, jsonReport, csvReport));

        assertThat(partial.baseline().evaluatedCases()).isEqualTo(2);
        assertThat(partial.enhanced().evaluatedCases()).isEqualTo(0);

        // Resume completes remaining baseline + all enhanced cases without re-running C-1, C-2 baseline
        var resumed = harness.run(
                cases,
                c -> outcome(c, "baseline", false),
                c -> outcome(c, "enhanced", true),
                new EvaluationHarness.Config("mock", false, Duration.ZERO, 10, checkpoint, jsonReport, csvReport));

        assertThat(resumed.liveModelMeasured()).isFalse();
        assertThat(resumed.baseline().evaluatedCases()).isEqualTo(3);
        assertThat(resumed.enhanced().evaluatedCases()).isEqualTo(3);
        assertThat(resumed.enhanced().executionAccuracy()).isEqualTo(1.0);
        assertThat(resumed.enhanced().securityRejectionRate()).isEqualTo(1.0);
        assertThat(Files.exists(jsonReport)).isTrue();
        assertThat(Files.exists(csvReport)).isTrue();
    }

    private static CaseOutcome outcome(EvaluationCase c, String pipeline, boolean enhanced) {
        boolean resolved = enhanced || c.expectedAmbiguities().isEmpty();
        return new CaseOutcome(
                c.id(),
                pipeline,
                c.category(),
                c.expectedSupported(),
                c.expectedSupported(),
                c.expectedSupported(),
                c.expectedSupported() && resolved,
                !c.expectedSupported(),
                c.expectedAmbiguities(),
                enhanced ? c.expectedAmbiguities() : List.of(),
                !c.expectedAmbiguities().isEmpty() && resolved,
                15L,
                enhanced ? 2 : 1,
                enhanced ? 250 : 150,
                false,
                null);
    }
}

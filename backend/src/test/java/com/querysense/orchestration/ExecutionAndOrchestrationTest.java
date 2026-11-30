package com.querysense.orchestration;

import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.execution.ChartSuggester;
import com.querysense.analytics.execution.ChartSuggestion.ChartType;
import com.querysense.analytics.execution.CsvExporter;
import com.querysense.analytics.execution.QueryExecutionService;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.analytics.execution.QueryResult.ColumnMeta;
import com.querysense.analytics.execution.QueryResult.ColumnType;
import com.querysense.analytics.generation.GeneratedQuery;
import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.generation.SqlGenerationService;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.SortDirection;
import com.querysense.analytics.validation.SqlValidationService;
import com.querysense.analytics.validation.ValidatedQuery;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmResult;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutionAndOrchestrationTest {

    @Test
    void csvExporterNeutralizesFormulaInjectionAndQuotesProperly() {
        var result = new QueryResult(
                List.of(
                        new ColumnMeta("=evil_header", ColumnType.STRING),
                        new ColumnMeta("customer_name", ColumnType.STRING),
                        new ColumnMeta("total_amount", ColumnType.DECIMAL),
                        new ColumnMeta("order_id", ColumnType.INTEGER)),
                List.of(
                        List.of("=cmd|' /C calc'!A0", "Alice, \"VIP\"", "1250.50", 42L),
                        List.of("+1+1", "-2+3", "0.00", 43L),
                        java.util.Arrays.asList("@SUM(1,1)", "\tcmd", null, 44L),
                        List.of(" =1+1", "safe", "10.00", 45L)),
                4, false, 5L);

        String csv = CsvExporter.toCsv(result);
        assertThat(csv).contains("'=evil_header,customer_name,total_amount,order_id\r\n");
        assertThat(csv).contains("'=cmd|' /C calc'!A0,\"Alice, \"\"VIP\"\"\",1250.50,42\r\n");
        assertThat(csv).contains("'+1+1,'-2+3,0.00,43\r\n");
        assertThat(csv).contains("\"'@SUM(1,1)\",'\tcmd,,44\r\n");
        assertThat(csv).contains("' =1+1,safe,10.00,45\r\n");
    }

    @Test
    void chartSuggesterGeneratesDeterministicChartsWithoutLlm() {
        var trendIntent = new QueryIntent(QueryOperation.TREND, null, "REVENUE",
                List.of("MONTH"), List.of(), null, null, null, 12);
        var trendResult = new QueryResult(
                List.of(new ColumnMeta("period", ColumnType.TIMESTAMP), new ColumnMeta("revenue", ColumnType.DECIMAL)),
                List.of(List.of("2026-01-01T00:00:00Z", "100.00"), List.of("2026-02-01T00:00:00Z", "200.00")),
                2, false, 4L);
        assertThat(ChartSuggester.suggest(trendIntent, trendResult))
                .isPresent()
                .hasValueSatisfying(c -> assertThat(c.type()).isEqualTo(ChartType.LINE));

        var distIntent = new QueryIntent(QueryOperation.DISTRIBUTION, null, "REVENUE",
                List.of("CITY"), List.of(), null, null, null, 10);
        var distResult = new QueryResult(
                List.of(new ColumnMeta("city", ColumnType.STRING), new ColumnMeta("revenue", ColumnType.DECIMAL)),
                List.of(List.of("Pune", "100.00"), List.of("Mumbai", "200.00")),
                2, false, 4L);
        assertThat(ChartSuggester.suggest(distIntent, distResult))
                .isPresent()
                .hasValueSatisfying(c -> assertThat(c.type()).isEqualTo(ChartType.PIE));

        var listIntent = new QueryIntent(QueryOperation.LIST, "orders", null,
                List.of(), List.of(), null, null, null, 20);
        assertThat(ChartSuggester.suggest(listIntent, distResult)).isEmpty();
    }

    @Test
    void orchestratorRepairsRecoverableSyntaxErrorOnceAndRevalidates() {
        var generation = mock(SqlGenerationService.class);
        var validation = mock(SqlValidationService.class);
        var execution = mock(QueryExecutionService.class);
        var orchestrator = new QueryOrchestrator(generation, validation, execution);

        var intent = new QueryIntent(QueryOperation.RANKING, null, "REVENUE",
                List.of("CITY"), List.of(), null, null, SortDirection.DESC, 5);
        var resolution = new ClarificationResolution(
                ClarificationResolution.Status.COMPLETE, intent, null, List.of(), List.of(), 0, null);

        var gen1 = new GeneratedQuery("SELECT bad", List.of(QueryParameter.integer("limit", 5)), List.of(), intent);
        var gen2 = new GeneratedQuery("SELECT good", List.of(QueryParameter.integer("limit", 5)), List.of(), intent);
        var val1 = mock(ValidatedQuery.class);
        var val2 = mock(ValidatedQuery.class);
        when(val2.assumptions()).thenReturn(List.of());

        when(generation.generateWithUsage(intent)).thenReturn(
                new SqlGenerationService.GenerationResult(gen1, new LlmResult.Usage(10, 10, 20), true));
        when(generation.repairWithUsage(intent, "SQLState 42601")).thenReturn(
                new SqlGenerationService.GenerationResult(gen2, new LlmResult.Usage(12, 8, 20), true));
        when(validation.validate(gen1)).thenReturn(val1);
        when(validation.validate(gen2)).thenReturn(val2);

        var syntaxFailure = new ApiException(ErrorCode.DATABASE_EXECUTION_FAILED,
                new DataAccessResourceFailureException("syntax", new SQLException("syntax error", "42601")));
        var successResult = new QueryResult(
                List.of(new ColumnMeta("city", ColumnType.STRING), new ColumnMeta("revenue", ColumnType.DECIMAL)),
                List.of(List.of("Pune", "500.00")), 1, false, 8L);

        when(execution.execute(val1)).thenThrow(syntaxFailure);
        when(execution.execute(val2)).thenReturn(successResult);

        var orchestrated = orchestrator.run(resolution, System.nanoTime());
        assertThat(orchestrated.result().rowCount()).isEqualTo(1);
        assertThat(orchestrated.metrics().llmCalls()).isEqualTo(2);
        assertThat(orchestrated.metrics().totalTokens()).isEqualTo(40);
        verify(validation, times(2)).validate(any());
    }

    @Test
    void orchestratorNeverRepairsAuthorizationOrPolicyViolations() {
        var generation = mock(SqlGenerationService.class);
        var validation = mock(SqlValidationService.class);
        var execution = mock(QueryExecutionService.class);
        var orchestrator = new QueryOrchestrator(generation, validation, execution);

        var intent = new QueryIntent(QueryOperation.LIST, "orders", null,
                List.of(), List.of(), null, null, null, 10);
        var resolution = new ClarificationResolution(
                ClarificationResolution.Status.COMPLETE, intent, null, List.of(), List.of(), 0, null);
        var gen1 = new GeneratedQuery("SELECT * FROM ecommerce.orders", List.of(), List.of(), intent);

        when(generation.generateWithUsage(intent)).thenReturn(
                new SqlGenerationService.GenerationResult(gen1, new LlmResult.Usage(5, 5, 10), true));
        when(validation.validate(gen1)).thenThrow(new ApiException(ErrorCode.SQL_POLICY_VIOLATION));

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> orchestrator.run(resolution, System.nanoTime()))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));

        verify(generation, never()).repairWithUsage(any(), any());
        verify(execution, never()).execute(any());

        // Also never repair DB-level 42501 insufficient privilege.
        var val1 = mock(ValidatedQuery.class);
        doReturn(val1).when(validation).validate(gen1);
        when(execution.execute(val1)).thenThrow(new ApiException(ErrorCode.DATABASE_EXECUTION_FAILED,
                new DataAccessResourceFailureException("denied", new SQLException("permission denied", "42501"))));

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> orchestrator.run(resolution, System.nanoTime()))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.DATABASE_EXECUTION_FAILED));
        verify(generation, never()).repairWithUsage(any(), any());
    }
}

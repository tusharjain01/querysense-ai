package com.querysense.orchestration;

import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.execution.ChartSuggester;
import com.querysense.analytics.execution.ChartSuggestion;
import com.querysense.analytics.execution.QueryExecutionService;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.analytics.generation.SqlGenerationService;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.validation.SqlValidationService;
import com.querysense.analytics.validation.ValidatedQuery;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmResult;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Coordinates SQL generation, fail-closed AST validation, read-only execution,
 * bounded single-attempt syntax repair, and deterministic chart suggestion.
 */
@Service
@Profile("!smoke")
public class QueryOrchestrator {
    private static final Set<String> RECOVERABLE_SQL_STATES = Set.of(
            "42601", // syntax_error
            "42803", // grouping_error
            "42703", // undefined_column
            "42883"  // undefined_function
    );

    private final SqlGenerationService generation;
    private final SqlValidationService validation;
    private final QueryExecutionService execution;

    public QueryOrchestrator(SqlGenerationService generation,
                             SqlValidationService validation,
                             QueryExecutionService execution) {
        this.generation = generation;
        this.validation = validation;
        this.execution = execution;
    }

    public record QueryMetrics(long executionTimeMs, long totalProcessingTimeMs, int llmCalls,
                               Integer inputTokens, Integer outputTokens, Integer totalTokens) {}

    public record OrchestratedResult(ValidatedQuery query, QueryResult result,
                                     ChartSuggestion suggestedChart, List<String> assumptions,
                                     QueryMetrics metrics) {}

    public OrchestratedResult run(ClarificationResolution resolution, long turnStartNanos) {
        QueryIntent intent = resolution.requireCompleteIntent();
        int llmCalls = 0;
        Integer inputTokens = null;
        Integer outputTokens = null;
        Integer totalTokens = null;

        var firstGen = generation.generateWithUsage(intent);
        if (!intent.recentOrderList()) {
            llmCalls++;
        }
        inputTokens = addTokens(inputTokens, firstGen.usage());
        outputTokens = addTokensOutput(outputTokens, firstGen.usage());
        totalTokens = addTokensTotal(totalTokens, firstGen.usage());

        // Never repair or retry authorization / policy violations.
        ValidatedQuery validated = validation.validate(firstGen.query());

        QueryResult result;
        try {
            result = execution.execute(validated);
        } catch (ApiException exception) {
            String recoverableState = recoverableSqlState(exception);
            if (recoverableState == null || intent.recentOrderList()) {
                throw exception;
            }
            var repairedGen = generation.repairWithUsage(intent, "SQLState " + recoverableState);
            llmCalls++;
            inputTokens = addTokens(inputTokens, repairedGen.usage());
            outputTokens = addTokensOutput(outputTokens, repairedGen.usage());
            totalTokens = addTokensTotal(totalTokens, repairedGen.usage());

            validated = validation.validate(repairedGen.query());
            result = execution.execute(validated);
        }

        ChartSuggestion chart = ChartSuggester.suggest(intent, result).orElse(null);
        long totalMs = (System.nanoTime() - turnStartNanos) / 1_000_000L;
        var metrics = new QueryMetrics(result.executionTimeMs(), totalMs, llmCalls,
                inputTokens, outputTokens, totalTokens);
        return new OrchestratedResult(validated, result, chart, validated.assumptions(), metrics);
    }

    private static String recoverableSqlState(ApiException exception) {
        if (exception.code() != ErrorCode.DATABASE_EXECUTION_FAILED) {
            return null;
        }
        Throwable cause = exception.getCause();
        while (cause != null) {
            if (cause instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                return state != null && RECOVERABLE_SQL_STATES.contains(state) ? state : null;
            }
            cause = cause.getCause();
        }
        return null;
    }

    private static Integer addTokens(Integer current, LlmResult.Usage usage) {
        if (usage == null || usage.inputTokens() == null) return current;
        return (current == null ? 0 : current) + usage.inputTokens();
    }

    private static Integer addTokensOutput(Integer current, LlmResult.Usage usage) {
        if (usage == null || usage.outputTokens() == null) return current;
        return (current == null ? 0 : current) + usage.outputTokens();
    }

    private static Integer addTokensTotal(Integer current, LlmResult.Usage usage) {
        if (usage == null || usage.totalTokens() == null) return current;
        return (current == null ? 0 : current) + usage.totalTokens();
    }
}

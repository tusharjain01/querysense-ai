package com.querysense.analytics.generation;

import com.querysense.analytics.intent.QueryIntent;
import java.util.List;
import java.util.Objects;

/**
 * Internal schema-grounded SQL candidate produced by {@link SqlGenerationService}.
 * Must pass independent AST validation (Phase 11) before execution.
 */
public record GeneratedQuery(String sql, List<QueryParameter> parameters,
                             List<String> assumptions, QueryIntent intent) {

    public GeneratedQuery {
        Objects.requireNonNull(sql, "SQL is required");
        Objects.requireNonNull(intent, "QueryIntent is required");
        parameters = List.copyOf(parameters);
        assumptions = List.copyOf(assumptions);
    }

    @Override
    public String toString() {
        return "GeneratedQuery[operation=" + intent.operation()
                + ", parameterCount=" + parameters.size() + "]";
    }
}

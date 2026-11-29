package com.querysense.analytics.validation;

import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.intent.QueryIntent;
import java.util.List;
import java.util.Objects;

/**
 * Capability type representing a SQL query that has passed full AST policy
 * validation. Its constructor is package-private so it can only be instantiated
 * by {@link SqlValidationService}.
 */
public final class ValidatedQuery {
    private final String sql;
    private final List<QueryParameter> parameters;
    private final List<String> assumptions;
    private final QueryIntent intent;

    ValidatedQuery(String sql, List<QueryParameter> parameters,
                   List<String> assumptions, QueryIntent intent) {
        this.sql = Objects.requireNonNull(sql, "SQL is required");
        this.parameters = List.copyOf(parameters);
        this.assumptions = List.copyOf(assumptions);
        this.intent = Objects.requireNonNull(intent, "QueryIntent is required");
    }

    public String sql() {
        return sql;
    }

    public List<QueryParameter> parameters() {
        return parameters;
    }

    public List<String> assumptions() {
        return assumptions;
    }

    public QueryIntent intent() {
        return intent;
    }

    @Override
    public String toString() {
        return "ValidatedQuery[operation=" + intent.operation()
                + ", parameterCount=" + parameters.size() + "]";
    }
}

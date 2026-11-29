package com.querysense.analytics.execution;

import com.querysense.analytics.execution.ChartSuggestion.ChartType;
import com.querysense.analytics.execution.QueryResult.ColumnMeta;
import com.querysense.analytics.execution.QueryResult.ColumnType;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import java.util.Optional;

/**
 * Deterministic chart suggestion derived purely from query operation and typed result metadata.
 */
public final class ChartSuggester {
    private ChartSuggester() {}

    public static Optional<ChartSuggestion> suggest(QueryIntent intent, QueryResult result) {
        if (intent == null || result == null || result.rows().isEmpty()) {
            return Optional.empty();
        }
        QueryOperation op = intent.operation();
        if (op == QueryOperation.LIST || op == QueryOperation.AGGREGATION) {
            return Optional.empty();
        }

        ColumnMeta xCol = null;
        ColumnMeta yCol = null;
        for (ColumnMeta col : result.columns()) {
            if (yCol == null && (col.type() == ColumnType.DECIMAL || col.type() == ColumnType.INTEGER)
                    && !col.name().endsWith("_id")) {
                yCol = col;
            } else if (xCol == null && (col.type() == ColumnType.STRING
                    || col.type() == ColumnType.DATE
                    || col.type() == ColumnType.TIMESTAMP)) {
                xCol = col;
            }
        }
        if (xCol == null || yCol == null) {
            return Optional.empty();
        }

        return switch (op) {
            case TREND -> result.rowCount() >= 2
                    ? Optional.of(new ChartSuggestion(ChartType.LINE, xCol.name(), yCol.name()))
                    : Optional.of(new ChartSuggestion(ChartType.BAR, xCol.name(), yCol.name()));
            case DISTRIBUTION -> result.rowCount() <= 6
                    ? Optional.of(new ChartSuggestion(ChartType.PIE, xCol.name(), yCol.name()))
                    : Optional.of(new ChartSuggestion(ChartType.BAR, xCol.name(), yCol.name()));
            case RANKING, COMPARISON -> Optional.of(new ChartSuggestion(ChartType.BAR, xCol.name(), yCol.name()));
            default -> Optional.empty();
        };
    }
}

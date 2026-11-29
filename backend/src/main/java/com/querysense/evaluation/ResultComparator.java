package com.querysense.evaluation;

import com.querysense.analytics.execution.QueryResult;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compares actual vs. reference {@link QueryResult} sets handling column counts,
 * duplicate rows (multiset semantics), optional row ordering, nulls, and numeric precision.
 */
public final class ResultComparator {
    private static final Object NULL_SENTINEL = new Object();

    private ResultComparator() {}

    public static boolean matches(QueryResult actual, QueryResult expected, boolean orderMatters) {
        if (actual == null || expected == null) {
            return false;
        }
        if (actual.truncated() || expected.truncated()
                || actual.columns().size() != expected.columns().size()) {
            return false;
        }
        if (actual.rows().size() != expected.rows().size()) {
            return false;
        }
        if (!validRows(actual) || !validRows(expected)) {
            return false;
        }
        for (int i = 0; i < actual.columns().size(); i++) {
            var left = actual.columns().get(i).type();
            var right = expected.columns().get(i).type();
            if (left != right && !(numeric(left) && numeric(right))) return false;
        }
        if (orderMatters) {
            for (int i = 0; i < actual.rows().size(); i++) {
                if (!normalizeRow(actual, actual.rows().get(i)).equals(normalizeRow(expected, expected.rows().get(i)))) {
                    return false;
                }
            }
            return true;
        }
        return toMultiset(actual).equals(toMultiset(expected));
    }

    private static boolean validRows(QueryResult result) {
        return result.rowCount() == result.rows().size()
                && result.rows().stream().allMatch(row -> row.size() == result.columns().size());
    }

    private static Map<List<Object>, Integer> toMultiset(QueryResult result) {
        Map<List<Object>, Integer> counts = new HashMap<>();
        for (List<Object> row : result.rows()) {
            counts.merge(normalizeRow(result, row), 1, Integer::sum);
        }
        return counts;
    }

    private static List<Object> normalizeRow(QueryResult result, List<Object> row) {
        List<Object> normalized = new ArrayList<>(row.size());
        for (int i = 0; i < row.size(); i++) {
            normalized.add(normalizeCell(row.get(i), result.columns().get(i).type()));
        }
        return normalized;
    }

    private static boolean numeric(QueryResult.ColumnType type) {
        return type == QueryResult.ColumnType.INTEGER || type == QueryResult.ColumnType.DECIMAL;
    }

    private static Object normalizeCell(Object cell, QueryResult.ColumnType type) {
        if (cell == null) return NULL_SENTINEL;
        if (numeric(type)) {
            try {
                return new BigDecimal(cell.toString()).stripTrailingZeros();
            } catch (NumberFormatException ignored) {
                return cell;
            }
        }
        return cell;
    }
}

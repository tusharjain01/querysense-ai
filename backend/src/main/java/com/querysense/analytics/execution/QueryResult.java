package com.querysense.analytics.execution;

import java.util.List;

/**
 * Bounded, typed analytics query result safe for JSON serialization and snapshot persistence.
 */
public record QueryResult(
        List<ColumnMeta> columns,
        List<List<Object>> rows,
        int rowCount,
        boolean truncated,
        long executionTimeMs) {

    public QueryResult {
        columns = List.copyOf(columns);
        rows = rows.stream().map(row -> {
            // Preserve null cell values while keeping row lists unmodifiable.
            var copy = new java.util.ArrayList<Object>(row.size());
            copy.addAll(row);
            return java.util.Collections.unmodifiableList(copy);
        }).toList();
    }

    public record ColumnMeta(String name, ColumnType type) {}

    public enum ColumnType {
        STRING, DECIMAL, INTEGER, BOOLEAN, DATE, TIMESTAMP
    }
}

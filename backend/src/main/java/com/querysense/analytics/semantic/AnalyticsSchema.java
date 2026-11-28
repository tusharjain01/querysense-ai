package com.querysense.analytics.semantic;

import java.util.List;
import java.util.Map;

/** Metadata for approved analytics views. Keys describe the logical grain of each view. */
public record AnalyticsSchema(Map<String, Table> tables, List<Relationship> relationships) {
    public AnalyticsSchema {
        tables = Map.copyOf(tables);
        relationships = List.copyOf(relationships);
    }

    public record Table(String name, Map<String, Column> columns, List<String> primaryKey) {
        public Table {
            columns = Map.copyOf(columns);
            primaryKey = List.copyOf(primaryKey);
        }
    }

    public record Column(String name, DataType type, Integer precision, Integer scale, boolean nullable) {}

    public enum DataType {
        BIGINT, INTEGER, NUMERIC, TEXT, VARCHAR, TIMESTAMPTZ;

        boolean numeric() {
            return this == BIGINT || this == INTEGER || this == NUMERIC;
        }
    }

    public record ColumnRef(String table, String column) {
        @Override
        public String toString() {
            return "analytics." + table + "." + column;
        }
    }

    /** Traversable only in the foreign-key to primary-key direction. */
    public record Relationship(ColumnRef foreignKey, ColumnRef primaryKey) {}
}

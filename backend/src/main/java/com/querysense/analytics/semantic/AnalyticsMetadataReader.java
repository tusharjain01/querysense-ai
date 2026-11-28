package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.AnalyticsSchema.Table;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

final class AnalyticsMetadataReader {
    private final JdbcTemplate jdbc;

    AnalyticsMetadataReader(DataSource dataSource, int timeoutSeconds) {
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException("Semantic metadata timeout must be positive");
        }
        jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(timeoutSeconds);
    }

    AnalyticsSchema read(SemanticConfig config) {
        var columnsByView = new HashMap<String, Map<String, Column>>();
        jdbc.query("""
                SELECT c.table_name, c.column_name, c.data_type, c.numeric_precision, c.numeric_scale, c.is_nullable
                FROM information_schema.columns c
                JOIN information_schema.views v
                  ON (c.table_catalog, c.table_schema, c.table_name) =
                     (v.table_catalog, v.table_schema, v.table_name)
                WHERE c.table_schema = 'analytics'
                  AND pg_catalog.has_column_privilege(
                      pg_catalog.format('%I.%I', c.table_schema, c.table_name), c.column_name, 'SELECT')
                """, rows -> {
            String viewName = rows.getString("table_name");
            String columnName = rows.getString("column_name");
            var view = config.views().get(viewName);
            if (view != null && view.columns().contains(columnName)) {
                var column = new Column(columnName, type(rows.getString("data_type")),
                        rows.getObject("numeric_precision", Integer.class), rows.getObject("numeric_scale", Integer.class),
                        "YES".equals(rows.getString("is_nullable")));
                columnsByView.computeIfAbsent(viewName, ignored -> new HashMap<>()).put(columnName, column);
            }
        });
        var tables = new HashMap<String, Table>();
        config.views().forEach((name, view) -> {
            var columns = columnsByView.getOrDefault(name, Map.of());
            if (!columns.keySet().equals(view.columns()) || !columns.containsKey(view.primaryKey())) {
                throw new IllegalStateException("Missing approved columns or primary key for analytics." + name);
            }
            tables.put(name, new Table(name, columns, List.of(view.primaryKey())));
        });
        return new AnalyticsSchema(tables, config.relationships());
    }

    private static DataType type(String name) {
        return switch (name) {
            case "bigint" -> DataType.BIGINT;
            case "integer" -> DataType.INTEGER;
            case "numeric" -> DataType.NUMERIC;
            case "text" -> DataType.TEXT;
            case "character varying" -> DataType.VARCHAR;
            case "timestamp with time zone" -> DataType.TIMESTAMPTZ;
            default -> throw new IllegalStateException("Unsupported analytics column type: " + name);
        };
    }
}

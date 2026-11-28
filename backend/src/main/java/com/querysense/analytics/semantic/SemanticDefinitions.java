package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.AnalyticsSchema.Relationship;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

public final class SemanticDefinitions {
    private SemanticDefinitions() {}

    public enum Calculation {
        SUM("sum(x)"),
        SUM_PRODUCT("sum(x * y)"),
        SUM_MARGIN("sum(x * (y - z))"),
        COUNT_DISTINCT("count(distinct x)"),
        AVERAGE("avg(x)");

        private final String rule;

        Calculation(String rule) {
            this.rule = rule;
        }

        public String rule() {
            return rule;
        }
    }
    public enum DimensionKind { FIELD, DAY, WEEK, MONTH }

    public record Filter(ColumnRef column, String value) {}

    public record Metric(String id, String grain, Calculation calculation, List<ColumnRef> operands,
                         List<Filter> requiredFilters, Set<String> dimensions) {
        public Metric {
            operands = List.copyOf(operands);
            requiredFilters = List.copyOf(requiredFilters);
            dimensions = Set.copyOf(dimensions);
        }
    }

    public record Dimension(String id, DimensionKind kind, ColumnRef column, ColumnRef entityKey) {}

    public record MetricPlan(Metric metric, List<Dimension> dimensions, List<Relationship> joins,
                             ZoneId businessTimezone) {
        public MetricPlan {
            dimensions = List.copyOf(dimensions);
            joins = List.copyOf(joins);
        }
    }

    public record SynonymMatch(String phrase, Set<String> metrics, Set<String> dimensions) {
        public SynonymMatch {
            metrics = Set.copyOf(metrics);
            dimensions = Set.copyOf(dimensions);
        }
    }
}

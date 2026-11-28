package com.querysense.analytics.intent;

import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import java.math.BigDecimal;
import java.util.List;

public record QueryFilter(ColumnRef column, FilterOperator operator, List<Value> values) {
    public QueryFilter {
        values = List.copyOf(values);
    }

    public sealed interface Value permits Text, Number {}
    public record Text(String value) implements Value {}
    public record Number(BigDecimal value) implements Value {}
}

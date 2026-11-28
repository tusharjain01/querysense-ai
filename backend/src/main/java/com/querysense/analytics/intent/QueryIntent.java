package com.querysense.analytics.intent;

import java.util.List;

public record QueryIntent(QueryOperation operation, String entity, String metric, List<String> dimensions,
                          List<QueryFilter> filters, TimeRange timeRange, TimeRange comparisonTimeRange,
                          SortDirection sortDirection, Integer limit) {
    public QueryIntent {
        dimensions = List.copyOf(dimensions);
        filters = List.copyOf(filters);
    }

    @Override
    public String toString() {
        return "QueryIntent[operation=" + operation + ", filter values redacted]";
    }
}

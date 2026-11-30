package com.querysense.analytics.intent;

import java.util.List;

public record QueryIntent(QueryOperation operation, String entity, String metric, List<String> dimensions,
                          List<QueryFilter> filters, TimeRange timeRange, TimeRange comparisonTimeRange,
                          SortDirection sortDirection, Integer limit) {
    public QueryIntent {
        dimensions = List.copyOf(dimensions);
        filters = List.copyOf(filters);
    }

    public boolean recentOrderList() {
        return operation == QueryOperation.LIST && "orders".equals(entity)
                && sortDirection == SortDirection.DESC && filters.isEmpty();
    }

    public boolean datedOrderRevenue() {
        return operation == QueryOperation.AGGREGATION && "orders".equals(entity) && "REVENUE".equals(metric)
                && dimensions.isEmpty() && filters.isEmpty() && timeRange != null && comparisonTimeRange == null;
    }

    public boolean monthlyOrderTrend() {
        return operation == QueryOperation.TREND && "orders".equals(entity) && "ORDER_COUNT".equals(metric)
                && dimensions.equals(List.of("MONTH")) && filters.isEmpty()
                && timeRange != null && comparisonTimeRange == null;
    }

    @Override
    public String toString() {
        return "QueryIntent[operation=" + operation + ", filter values redacted]";
    }
}

package com.querysense.conversation;

import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.QueryFilter;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Distinguishes a new question from a refinement of the previous query.
 * <p>
 * When the new intent refines the previous resolved intent (for example changing filters,
 * metrics, dates, sorting, or limits), unrelated fields carry forward unless explicitly
 * overridden. The merged intent is revalidated against the semantic catalog; if the
 * combination is incompatible, the new intent is treated as a standalone new question.
 */
final class FollowUpResolver {

    private FollowUpResolver() {}

    static IntentAnalysis resolve(QueryIntent previous, IntentAnalysis current,
                                  IntentExtractionService intentExtraction) {
        if (previous == null || current.intent() == null
                || current.status() == IntentAnalysis.Status.UNSUPPORTED) {
            return current;
        }
        if (!isRefinement(previous, current.intent())) {
            return current;
        }
        var merged = merge(previous, current.intent());
        if (intentExtraction != null) {
            var revalidated = intentExtraction.revalidate(merged, current.ambiguities());
            if (revalidated.status() == IntentAnalysis.Status.UNSUPPORTED) {
                return current;
            }
            return revalidated;
        }
        return new IntentAnalysis(current.status(), merged,
                current.ambiguities(), current.unsupportedReason());
    }

    private static boolean isRefinement(QueryIntent previous, QueryIntent current) {
        // A request that supplies no query fields has no refinement to apply.
        if (current.operation() == null && current.entity() == null && current.metric() == null
                && current.dimensions().isEmpty() && current.filters().isEmpty()
                && current.timeRange() == null && current.comparisonTimeRange() == null
                && current.sortDirection() == null && current.limit() == null) {
            return false;
        }
        // Different explicit entity signals a new question.
        if (current.entity() != null && previous.entity() != null
                && !current.entity().equals(previous.entity())) {
            return false;
        }
        // Switching between LIST (row-level) and metric-based operations signals a new question.
        if (current.operation() != null && previous.operation() != null
                && (current.operation() == QueryOperation.LIST) != (previous.operation() == QueryOperation.LIST)) {
            return false;
        }
        // A new query that specifies both a different operation and a different metric is a new question.
        if (current.operation() != null && previous.operation() != null
                && current.operation() != previous.operation()
                && current.metric() != null && previous.metric() != null
                && !current.metric().equals(previous.metric())) {
            return false;
        }
        return true;
    }

    private static QueryIntent merge(QueryIntent previous, QueryIntent current) {
        QueryOperation operation = coalesce(current.operation(), previous.operation());
        String entity = coalesce(current.entity(), previous.entity());
        String metric = coalesce(current.metric(), previous.metric());

        List<String> dimensions = current.dimensions().isEmpty()
                ? previous.dimensions() : current.dimensions();
        List<QueryFilter> filters = mergeFilters(previous.filters(), current.filters());

        var timeRange = current.timeRange() != null ? current.timeRange() : previous.timeRange();
        var comparisonRange = current.comparisonTimeRange() != null
                ? current.comparisonTimeRange() : previous.comparisonTimeRange();

        var sortDirection = operation == QueryOperation.RANKING
                ? coalesce(current.sortDirection(), previous.sortDirection())
                : null;
        Integer limit = current.limit() != null ? current.limit() : previous.limit();

        return new QueryIntent(operation, entity, metric, dimensions, filters,
                timeRange, comparisonRange, sortDirection, limit);
    }

    private static List<QueryFilter> mergeFilters(List<QueryFilter> previous, List<QueryFilter> current) {
        if (current.isEmpty()) return previous;
        if (previous.isEmpty()) return current;

        var merged = new ArrayList<>(current);
        for (var prev : previous) {
            boolean overridden = current.stream().anyMatch(f ->
                    Objects.equals(f.column(), prev.column()));
            if (!overridden) {
                merged.add(prev);
            }
        }
        return List.copyOf(merged);
    }

    private static <T> T coalesce(T current, T previous) {
        return current != null ? current : previous;
    }
}

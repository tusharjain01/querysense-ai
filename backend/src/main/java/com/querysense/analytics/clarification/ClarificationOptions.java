package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.semantic.SemanticDefinitions.DimensionKind;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!smoke")
final class ClarificationOptions {
    static final List<String> PERIODS = List.of("TODAY", "YESTERDAY", "THIS_WEEK", "LAST_WEEK", "THIS_MONTH",
            "LAST_MONTH", "THIS_QUARTER", "LAST_QUARTER",
            "THIS_FISCAL_QUARTER", "LAST_FISCAL_QUARTER", "THIS_YEAR", "LAST_YEAR");

    private final SchemaRegistryService registry;

    ClarificationOptions(SchemaRegistryService registry) {
        this.registry = registry;
    }

    ClarificationQuestion question(QueryIntent intent, Ambiguity ambiguity) {
        var supported = keys(intent, ambiguity.field());
        var choices = ambiguity.candidates().isEmpty() ? supported
                : supported.stream().filter(ambiguity.candidates()::contains).toList();
        return new ClarificationQuestion(ambiguity.field(), prompt(ambiguity), choices.stream()
                .map(key -> new ClarificationOption(id(ambiguity.field(), key), label(ambiguity.field(), key))).toList());
    }

    static String id(Field field, String key) {
        return field.name().toLowerCase(Locale.ROOT) + ":" + key;
    }

    static String key(ClarificationOption option) {
        return option.id().substring(option.id().indexOf(':') + 1);
    }

    private List<String> keys(QueryIntent intent, Field field) {
        return switch (field) {
            case OPERATION -> Arrays.stream(QueryOperation.values())
                    .filter(operation -> intent.metric() == null || operation != QueryOperation.LIST)
                    .filter(operation -> intent.comparisonTimeRange() == null || operation == QueryOperation.COMPARISON)
                    .filter(operation -> intent.sortDirection() == null || operation == QueryOperation.RANKING)
                    .map(Enum::name).sorted().toList();
            case ENTITY -> registry.schema().tables().keySet().stream()
                    .filter(entity -> intent.metric() == null || registry.metrics().get(intent.metric()).grain().equals(entity))
                    .sorted().toList();
            case METRIC -> registry.metrics().values().stream()
                    .filter(metric -> metric.dimensions().containsAll(intent.dimensions()))
                    .filter(metric -> intent.entity() == null || metric.grain().equals(intent.entity()))
                    .filter(metric -> intent.filters().stream().allMatch(filter -> canReach(metric.grain(), filter.column())))
                    .map(metric -> metric.id()).sorted().toList();
            case DIMENSION -> registry.dimensions().values().stream()
                    .filter(dimension -> !intent.dimensions().contains(dimension.id()))
                    .filter(dimension -> intent.metric() == null
                            || registry.metrics().get(intent.metric()).dimensions().contains(dimension.id()))
                    .filter(dimension -> intent.operation() != QueryOperation.DISTRIBUTION
                            || dimension.kind() == DimensionKind.FIELD && intent.dimensions().isEmpty())
                    .filter(dimension -> intent.operation() != QueryOperation.TREND
                            || (dimension.kind() != DimensionKind.FIELD) == intent.dimensions().stream()
                            .map(registry.dimensions()::get).noneMatch(current -> current.kind() != DimensionKind.FIELD))
                    .map(dimension -> dimension.id()).sorted().toList();
            case TIME_RANGE, COMPARISON_TIME_RANGE -> {
                String grain = intent.metric() == null ? intent.entity() : registry.metrics().get(intent.metric()).grain();
                yield grain == null || canReach(grain, new ColumnRef("orders", "order_date")) ? PERIODS : List.of();
            }
            case SORT_DIRECTION -> List.of("ASC", "DESC");
            case FILTER, LIMIT -> List.of();
        };
    }

    private boolean canReach(String grain, ColumnRef ref) {
        try {
            return registry.resolveColumn(grain, ref) != null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String label(Field field, String key) {
        if (field == Field.SORT_DIRECTION) {
            return key.equals("ASC") ? "Lowest first" : "Highest first";
        }
        String words = key.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static String prompt(Ambiguity ambiguity) {
        return switch (ambiguity.field()) {
            case OPERATION -> "What kind of analytics result do you want?";
            case ENTITY -> "Which analytics records should I use?";
            case METRIC -> "Which business metric should I use?";
            case DIMENSION -> "How should I group the results?";
            case FILTER -> "Which field, operator, and value should I filter by?";
            case TIME_RANGE -> "What date range should I use?";
            case COMPARISON_TIME_RANGE -> "Which period should I compare it with?";
            case SORT_DIRECTION -> "Should I rank the highest or lowest values first?";
            case LIMIT -> "How many results should I return?";
        };
    }
}

package com.querysense.analytics.intent;

import com.fasterxml.jackson.databind.JsonNode;
import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.semantic.SemanticDefinitions.DimensionKind;
import com.querysense.analytics.semantic.SemanticDefinitions.SynonymMatch;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static com.querysense.analytics.intent.AmbiguityCandidate.Field.*;
import static com.querysense.analytics.intent.IntentAnalysis.Status.*;
import static com.querysense.analytics.intent.IntentAnalysis.UnsupportedReason.*;

final class IntentValidator {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(IntentValidator.class);
    private static final ColumnRef ORDER_DATE = new ColumnRef("orders", "order_date");
    private static final ColumnRef STATUS = new ColumnRef("orders", "status");
    private static final Set<String> ORDER_STATUSES = Set.of("COMPLETED", "PENDING", "CANCELLED");

    private final SchemaRegistryService registry;
    private final Validator beanValidator;
    private final int maxResults;

    IntentValidator(SchemaRegistryService registry, Validator beanValidator, int maxResults) {
        if (maxResults < 1 || maxResults > 1_000) {
            throw new IllegalArgumentException("Intent max-results must be in [1, 1000]");
        }
        this.registry = registry;
        this.beanValidator = beanValidator;
        this.maxResults = maxResults;
    }

    IntentAnalysis validate(IntentProposal proposal, List<SynonymMatch> matches, Instant receivedAt) {
        require(proposal != null && beanValidator.validate(proposal).isEmpty());
        if (!proposal.supported()) {
            return unsupported(OUT_OF_SCOPE);
        }
        TimeRange period;
        TimeRange comparison;
        var zone = registry.businessTimezone();
        var today = receivedAt.atZone(zone).toLocalDate();
        try {
            period = IntentTimeResolver.resolve(proposal.timeRange(), zone, today, registry.fiscalYearStartMonth());
            comparison = IntentTimeResolver.resolve(proposal.comparisonTimeRange(), zone, today, registry.fiscalYearStartMonth());
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw invalid();
        }
        return validateResolved(proposal, matches, period, comparison);
    }

    IntentAnalysis validateResolved(IntentProposal proposal, List<SynonymMatch> matches,
                                    TimeRange period, TimeRange comparison) {
        require(proposal != null && beanValidator.validate(proposal).isEmpty());
        if (!proposal.supported()) {
            return unsupported(OUT_OF_SCOPE);
        }
        var operation = proposal.operation();
        var entity = identifier(proposal.entity());
        var metric = identifier(proposal.metric());
        var dimensions = items(proposal.dimensions());
        var filters = items(proposal.filters());
        require(new HashSet<>(dimensions).size() == dimensions.size());
        require(proposal.limit() == null || (proposal.limit() >= 1 && proposal.limit() <= maxResults));
        if (entity != null && !registry.schema().tables().containsKey(entity)) {
            return unsupported(UNKNOWN_ENTITY);
        }
        if (metric != null && !registry.metrics().containsKey(metric)) {
            return unsupported(UNKNOWN_METRIC);
        }
        if (!registry.dimensions().keySet().containsAll(dimensions)) {
            return unsupported(UNKNOWN_DIMENSION);
        }
        if (operation != QueryOperation.COMPARISON && operation != null && comparison != null) {
            return unsupported(INCOMPATIBLE_SELECTION);
        }
        require(period == null || !period.equals(comparison));

        var ambiguities = readAmbiguities(proposal, entity, metric);
        require(period == null || !ambiguities.containsKey(TIME_RANGE));
        require(comparison == null || !ambiguities.containsKey(COMPARISON_TIME_RANGE));
        boolean recentOrderList = operation == QueryOperation.LIST && "orders".equals(entity)
                && proposal.sortDirection() == SortDirection.DESC && filters.isEmpty();
        if (operation != null && operation != QueryOperation.RANKING && !recentOrderList
                && (proposal.sortDirection() != null || ambiguities.containsKey(SORT_DIRECTION))) {
            return unsupported(INCOMPATIBLE_SELECTION);
        }
        if (operation != QueryOperation.LIST && !ambiguities.containsKey(OPERATION)) {
            var competingMetrics = competingMetrics(matches);
            if (!competingMetrics.isEmpty()) {
                metric = null;
                ambiguities.put(METRIC, competingMetrics);
            }
        }

        String grain = entity;
        if (operation == QueryOperation.LIST) {
            if (metric != null || !dimensions.isEmpty() || ambiguities.containsKey(METRIC)
                    || ambiguities.containsKey(DIMENSION)) {
                return unsupported(INCOMPATIBLE_SELECTION);
            }
            if (entity == null) {
                ambiguities.putIfAbsent(ENTITY, List.of());
            }
        } else if (metric != null) {
            grain = registry.metrics().get(metric).grain();
            if (entity != null && !entity.equals(grain)) {
                return unsupported(INCOMPATIBLE_SELECTION);
            }
            try {
                registry.resolve(metric, Set.copyOf(dimensions));
            } catch (IllegalArgumentException exception) {
                return unsupported(INCOMPATIBLE_SELECTION);
            }
        } else if (operation != null) {
            ambiguities.putIfAbsent(METRIC, List.of());
        }
        var metricCandidates = ambiguities.getOrDefault(METRIC, List.of());
        if (!metricCandidates.isEmpty()) {
            var compatible = metricCandidates.stream().filter(candidate -> {
                var definition = registry.metrics().get(candidate);
                return definition.dimensions().containsAll(dimensions)
                        && (entity == null || entity.equals(definition.grain()));
            }).toList();
            if (compatible.isEmpty()) {
                return unsupported(INCOMPATIBLE_SELECTION);
            }
            ambiguities.put(METRIC, compatible);
        }

        if (operation == null) {
            ambiguities.putIfAbsent(OPERATION, List.of());
        }
        if ((period != null || comparison != null) && !canUseOrderDate(grain)) {
            return unsupported(UNSUPPORTED_TIME_RANGE);
        }
        if (comparison != null && period == null) {
            ambiguities.putIfAbsent(TIME_RANGE, List.of());
        }
        if (operation == QueryOperation.COMPARISON && dimensions.isEmpty() && comparison == null) {
            if (period == null) {
                ambiguities.putIfAbsent(TIME_RANGE, List.of());
            }
            ambiguities.putIfAbsent(COMPARISON_TIME_RANGE, List.of());
        }
        long timeDimensions = dimensions.stream().map(registry.dimensions()::get)
                .filter(dimension -> dimension.kind() != DimensionKind.FIELD).count();
        if (operation == QueryOperation.TREND && timeDimensions == 0
                || operation == QueryOperation.DISTRIBUTION && dimensions.isEmpty()) {
            ambiguities.putIfAbsent(DIMENSION, List.of());
        }
        if (operation == QueryOperation.TREND && timeDimensions > 1
                || operation == QueryOperation.DISTRIBUTION && (dimensions.size() > 1 || timeDimensions > 0)) {
            return unsupported(INCOMPATIBLE_SELECTION);
        }
        if (operation == QueryOperation.RANKING) {
            if (dimensions.isEmpty()) {
                ambiguities.putIfAbsent(DIMENSION, List.of());
            }
            if (proposal.sortDirection() == null) {
                ambiguities.putIfAbsent(SORT_DIRECTION, List.of("ASC", "DESC"));
            }
        }

        var validatedFilters = new ArrayList<QueryFilter>();
        for (var filter : filters) {
            var validated = filter(filter, grain, operation != null && operation != QueryOperation.LIST || metric != null);
            if (validated == null) {
                return unsupported(UNSUPPORTED_FILTER);
            }
            validatedFilters.add(validated);
        }

        var intent = new QueryIntent(operation, entity, metric, dimensions, validatedFilters, period, comparison,
                proposal.sortDirection(), proposal.limit());
        var candidates = ambiguities.entrySet().stream()
                .map(entry -> new AmbiguityCandidate(entry.getKey(), entry.getValue())).toList();
        return new IntentAnalysis(candidates.isEmpty() ? CLEAR : AMBIGUOUS, intent, candidates, null);
    }

    private EnumMap<AmbiguityCandidate.Field, List<String>> readAmbiguities(
            IntentProposal proposal, String entity, String metric) {
        var result = new EnumMap<AmbiguityCandidate.Field, List<String>>(AmbiguityCandidate.Field.class);
        for (var ambiguity : items(proposal.ambiguities())) {
            var field = ambiguity.field();
            var options = items(ambiguity.candidates());
            require(switch (field) {
                case OPERATION -> proposal.operation() == null;
                case ENTITY -> entity == null;
                case METRIC -> metric == null;
                case TIME_RANGE -> proposal.timeRange() == null;
                case COMPARISON_TIME_RANGE -> proposal.comparisonTimeRange() == null;
                case SORT_DIRECTION -> proposal.sortDirection() == null;
                case LIMIT -> proposal.limit() == null;
                case DIMENSION, FILTER -> true;
            });
            require(new HashSet<>(options).size() == options.size() && result.putIfAbsent(field, options) == null);
            require(options.stream().allMatch(option -> knownCandidate(field, option)));
        }
        return result;
    }

    private boolean knownCandidate(AmbiguityCandidate.Field field, String option) {
        return switch (field) {
            case OPERATION -> enumContains(QueryOperation.values(), option);
            case ENTITY -> registry.schema().tables().containsKey(option);
            case METRIC -> registry.metrics().containsKey(option);
            case DIMENSION -> registry.dimensions().containsKey(option);
            case SORT_DIRECTION -> enumContains(SortDirection.values(), option);
            case TIME_RANGE, COMPARISON_TIME_RANGE -> enumContains(IntentProposal.PeriodKind.values(), option)
                    && !option.equals("ABSOLUTE") && !option.equals("LAST_N_DAYS");
            case FILTER, LIMIT -> false;
        };
    }

    private static boolean enumContains(Enum<?>[] constants, String option) {
        for (var constant : constants) {
            if (constant.name().equals(option)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> competingMetrics(List<SynonymMatch> matches) {
        var explicit = new HashSet<String>();
        var competing = new TreeSet<String>();
        for (var match : matches) {
            if (match.metrics().size() == 1) {
                explicit.addAll(match.metrics());
            } else {
                competing.addAll(match.metrics());
            }
        }
        if (explicit.size() == 1) {
            competing.retainAll(explicit);
        } else {
            competing.addAll(explicit);
        }
        return competing.size() > 1 ? List.copyOf(competing) : List.of();
    }

    private QueryFilter filter(IntentProposal.Filter filter, String grain, boolean completedMetric) {
        var reference = filter.column().split("\\.", -1);
        require(reference.length == 2 && !reference[0].isBlank() && !reference[1].isBlank());
        var ref = new ColumnRef(reference[0], reference[1]);
        Column column;
        try {
            column = grain == null ? approvedColumn(ref) : registry.resolveColumn(grain, ref);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        if (column == null || column.type() == DataType.TIMESTAMPTZ) {
            return null;
        }

        if (filter.operator() != FilterOperator.IN) {
            require(filter.values().size() == 1);
        }
        boolean text = column.type() == DataType.TEXT || column.type() == DataType.VARCHAR;
        if (text && filter.operator() != FilterOperator.EQ && filter.operator() != FilterOperator.NE
                && filter.operator() != FilterOperator.IN) {
            return null;
        }
        var values = new ArrayList<QueryFilter.Value>();
        for (var node : filter.values()) {
            if (text) {
                require(node.isTextual() && !node.textValue().isBlank() && node.textValue().length() <= 256
                        && node.textValue().indexOf(0) < 0);
                String value = node.textValue();
                if (ref.equals(STATUS) && (!ORDER_STATUSES.contains(value)
                        || completedMetric && (!value.equals("COMPLETED") || filter.operator() == FilterOperator.NE))) {
                    return null;
                }
                values.add(new QueryFilter.Text(value));
            } else {
                values.add(new QueryFilter.Number(number(node, column)));
            }
        }
        return new QueryFilter(ref, filter.operator(), values);
    }

    private static BigDecimal number(JsonNode node, Column column) {
        require(node.isNumber() && (!node.isFloatingPointNumber() || Double.isFinite(node.doubleValue())));
        var value = node.decimalValue();
        require(Math.abs((long) value.scale()) <= 64 && value.precision() <= 64);
        if (column.type() != DataType.NUMERIC) {
            try {
                if (column.type() == DataType.INTEGER) {
                    value.intValueExact();
                } else {
                    value.longValueExact();
                }
            } catch (ArithmeticException exception) {
                throw invalid();
            }
        } else if (column.precision() != null && column.scale() != null) {
            var normalized = value.stripTrailingZeros();
            require(normalized.scale() <= column.scale()
                    && normalized.precision() - normalized.scale() <= column.precision() - column.scale());
        }
        return value;
    }

    private Column approvedColumn(ColumnRef ref) {
        var table = registry.schema().tables().get(ref.table());
        return table == null ? null : table.columns().get(ref.column());
    }

    private boolean canUseOrderDate(String grain) {
        if (grain == null) {
            return true;
        }
        try {
            return registry.resolveColumn(grain, ORDER_DATE) != null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String identifier(String value) {
        require(value == null || !value.isBlank());
        return value;
    }

    private static <T> List<T> items(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static IntentAnalysis unsupported(IntentAnalysis.UnsupportedReason reason) {
        return new IntentAnalysis(UNSUPPORTED, null, List.of(), reason);
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw invalid();
        }
    }

    static ApiException invalid() {
        var frame = StackWalker.getInstance().walk(s -> s.skip(1).findFirst().orElse(null));
        log.atWarn().addKeyValue("caller", frame != null ? frame.getMethodName() + ":" + frame.getLineNumber() : "unknown")
                .log("intent.validation.rejected");
        return new ApiException(ErrorCode.INVALID_INTENT);
    }
}

package com.querysense.analytics.semantic;

import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.AnalyticsSchema.Relationship;
import com.querysense.analytics.semantic.SemanticDefinitions.Dimension;
import com.querysense.analytics.semantic.SemanticDefinitions.DimensionKind;
import com.querysense.analytics.semantic.SemanticDefinitions.Filter;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import com.querysense.analytics.semantic.SemanticDefinitions.MetricPlan;
import com.querysense.analytics.semantic.SemanticDefinitions.SynonymMatch;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

final class SemanticCatalog {
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Pattern ID = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Filter COMPLETED = new Filter(new ColumnRef("orders", "status"), "COMPLETED");

    final AnalyticsSchema schema;
    final String version;
    final ZoneId timezone;
    final Map<String, Metric> metrics;
    final Map<String, Dimension> dimensions;
    private final Map<String, Map<String, List<Relationship>>> paths;
    private final Map<String, SemanticConfig.Targets> synonyms;
    private final int maxSynonymWords;

    SemanticCatalog(SemanticConfig config, AnalyticsSchema schema) {
        this.schema = schema;
        version = config.version();
        require(version != null && version.matches("[a-z0-9][a-z0-9._-]*"), "Invalid catalog version");
        timezone = ZoneId.of(config.businessTimezone());
        require(!schema.tables().isEmpty(), "No approved analytics views");
        schema.tables().forEach((name, table) -> {
            require(IDENTIFIER.matcher(name).matches(), "Invalid view name");
            table.columns().keySet().forEach(column ->
                    require(IDENTIFIER.matcher(column).matches(), "Invalid column name"));
        });
        paths = indexPaths();
        dimensions = index(config.dimensions(), Dimension::id);
        dimensions.values().forEach(this::validateDimension);
        metrics = index(config.metrics(), Metric::id);
        require(!metrics.isEmpty(), "No metrics defined");
        metrics.values().forEach(this::validateMetric);
        var phrases = new HashMap<String, SemanticConfig.Targets>();
        config.synonyms().forEach((phrase, targets) -> {
            String normalized = String.join(" ", words(phrase));
            require(!normalized.isEmpty() && phrases.putIfAbsent(normalized, targets) == null,
                    "Empty or duplicate synonym: " + phrase);
            require(metrics.keySet().containsAll(targets.metrics())
                    && dimensions.keySet().containsAll(targets.dimensions()), "Unknown synonym target: " + phrase);
        });
        synonyms = Map.copyOf(phrases);
        maxSynonymWords = synonyms.keySet().stream().mapToInt(phrase -> phrase.split(" ").length).max().orElse(0);
    }

    List<SynonymMatch> link(String input) {
        var tokens = words(input);
        var matches = new LinkedHashSet<SynonymMatch>();
        for (int start = 0; start < tokens.size();) {
            int length = Math.min(maxSynonymWords, tokens.size() - start);
            for (; length > 0; length--) {
                String phrase = String.join(" ", tokens.subList(start, start + length));
                var targets = synonyms.get(phrase);
                if (targets != null) {
                    if (!targets.metrics().isEmpty() || !targets.dimensions().isEmpty()) {
                        matches.add(new SynonymMatch(phrase, targets.metrics(), targets.dimensions()));
                    }
                    break;
                }
            }
            start += Math.max(1, length);
        }
        return List.copyOf(matches);
    }

    MetricPlan plan(String metricId, Set<String> dimensionIds) {
        Metric metric = metrics.get(metricId);
        require(metric != null, "Unknown metric identifier");
        require(metric.dimensions().containsAll(dimensionIds), "Unsupported dimension for " + metricId);
        var selected = dimensionIds.stream().sorted().map(dimensions::get).toList();
        var joins = new LinkedHashSet<Relationship>();
        metric.requiredFilters().forEach(filter -> joins.addAll(path(metric.grain(), filter.column().table())));
        selected.forEach(dimension -> joins.addAll(path(metric.grain(), dimension.column().table())));
        return new MetricPlan(metric, selected, List.copyOf(joins), timezone);
    }

    private Map<String, Map<String, List<Relationship>>> indexPaths() {
        var outgoing = new HashMap<String, List<Relationship>>();
        var foreignKeys = new HashSet<ColumnRef>();
        for (var relation : schema.relationships()) {
            var from = relation.foreignKey();
            var to = relation.primaryKey();
            require(column(from).type() == column(to).type() && isKey(to), "Invalid relationship: " + relation);
            require(foreignKeys.add(from), "Duplicate outgoing foreign key: " + from);
            outgoing.computeIfAbsent(from.table(), ignored -> new ArrayList<>()).add(relation);
        }
        var result = new HashMap<String, Map<String, List<Relationship>>>();
        for (String root : schema.tables().keySet()) {
            var reachable = new HashMap<String, List<Relationship>>();
            indexPaths(root, List.of(), outgoing, reachable);
            result.put(root, Map.copyOf(reachable));
        }
        return Map.copyOf(result);
    }

    private static void indexPaths(String table, List<Relationship> path,
                                   Map<String, List<Relationship>> outgoing,
                                   Map<String, List<Relationship>> reachable) {
        require(reachable.putIfAbsent(table, path) == null, "Cyclic or ambiguous join path to analytics." + table);
        for (var edge : outgoing.getOrDefault(table, List.of())) {
            var next = new ArrayList<>(path);
            next.add(edge);
            indexPaths(edge.primaryKey().table(), List.copyOf(next), outgoing, reachable);
        }
    }

    private void validateMetric(Metric metric) {
        require(metric.calculation() != null && paths.containsKey(metric.grain()), "Invalid metric: " + metric.id());
        int arity = switch (metric.calculation()) {
            case SUM, COUNT_DISTINCT, AVERAGE -> 1;
            case SUM_PRODUCT -> 2;
            case SUM_MARGIN -> 3;
        };
        require(metric.operands().size() == arity, "Invalid operands for " + metric.id());
        for (var operand : metric.operands()) {
            require(operand.table().equals(metric.grain()) && column(operand).type().numeric(),
                    "Measure must be numeric and at its metric grain: " + operand);
        }
        if (metric.calculation() == SemanticDefinitions.Calculation.COUNT_DISTINCT) {
            require(isKey(metric.operands().getFirst()), "Distinct count requires a grain key");
        }
        require(metric.requiredFilters().equals(List.of(COMPLETED)), "Metric must filter completed orders: " + metric.id());
        metric.requiredFilters().forEach(filter -> {
            var type = column(filter.column()).type();
            require(type == DataType.TEXT || type == DataType.VARCHAR, "Invalid completed status column type");
        });
        require(dimensions.keySet().containsAll(metric.dimensions()), "Unknown metric dimension: " + metric.id());
        plan(metric.id(), metric.dimensions());
    }

    private void validateDimension(Dimension dimension) {
        var column = column(dimension.column());
        require(dimension.kind() != null, "Missing dimension kind: " + dimension.id());
        if (dimension.kind() != DimensionKind.FIELD) {
            require(column.type() == DataType.TIMESTAMPTZ && dimension.entityKey() == null,
                    "Invalid time dimension: " + dimension.id());
        }
        if (dimension.entityKey() != null) {
            require(dimension.entityKey().table().equals(dimension.column().table()) && isKey(dimension.entityKey()),
                    "Invalid dimension entity key: " + dimension.id());
        }
    }

    Column column(ColumnRef ref) {
        require(ref != null, "Missing column reference");
        var table = schema.tables().get(ref.table());
        require(table != null && table.columns().containsKey(ref.column()), "Unsupported analytics column: " + ref);
        return table.columns().get(ref.column());
    }

    private boolean isKey(ColumnRef ref) {
        return schema.tables().get(ref.table()).primaryKey().equals(List.of(ref.column()));
    }

    List<Relationship> path(String from, String to) {
        var path = paths.getOrDefault(from, Map.of()).get(to);
        require(path != null, "No fan-out-safe join from analytics." + from + " to analytics." + to);
        return path;
    }

    private static <T> Map<String, T> index(List<T> entries, Function<T, String> key) {
        var result = new HashMap<String, T>();
        for (T entry : entries) {
            String id = key.apply(entry);
            require(id != null && ID.matcher(id).matches() && result.putIfAbsent(id, entry) == null,
                    "Invalid or duplicate semantic identifier");
        }
        return Map.copyOf(result);
    }

    Map<String, List<String>> metricSynonyms() {
        return synonymsByTarget(SemanticConfig.Targets::metrics);
    }

    Map<String, List<String>> dimensionSynonyms() {
        return synonymsByTarget(SemanticConfig.Targets::dimensions);
    }

    private Map<String, List<String>> synonymsByTarget(Function<SemanticConfig.Targets, Set<String>> selector) {
        var grouped = new HashMap<String, List<String>>();
        synonyms.forEach((phrase, targets) -> {
            for (String targetId : selector.apply(targets)) {
                grouped.computeIfAbsent(targetId, ignored -> new ArrayList<>()).add(phrase);
            }
        });
        grouped.values().forEach(list -> list.sort(String::compareTo));
        return grouped.entrySet().stream()
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, e -> List.copyOf(e.getValue())));
    }

    private static List<String> words(String text) {
        return WORD.matcher(text.toLowerCase(Locale.ROOT)).results().map(match -> match.group()).toList();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}

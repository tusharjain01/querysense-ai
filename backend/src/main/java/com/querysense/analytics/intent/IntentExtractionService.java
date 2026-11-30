package com.querysense.analytics.intent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.Table;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.semantic.SemanticDefinitions.SynonymMatch;
import com.querysense.llm.LlmException;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import jakarta.validation.Validator;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!smoke")
public class IntentExtractionService {
    private static final Pattern GENERIC_ANALYTICS_REQUEST = Pattern.compile(
            "show\\s+analytics[.!?]?", Pattern.CASE_INSENSITIVE);

    private static final Pattern MONTHLY_REVENUE_REQUEST = Pattern.compile(
            "(?:(?:what\\s+is|show(?:\\s+me)?|give\\s+me)\\s+)?(?:our\\s+|the\\s+)?"
                    + "total\\s+revenue\\s+(?:for\\s+)?last\\s+month[.!?]?",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern YEARLY_ORDER_TREND_REQUEST = Pattern.compile(
            "monthly\\s+order\\s+count\\s+trend\\s+this\\s+year[.!?]?", Pattern.CASE_INSENSITIVE);

    private final LlmGateway gateway;
    private final SchemaRegistryService registry;
    private final IntentValidator validator;
    private final Clock clock;
    private final int maxResults;

    public IntentExtractionService(LlmGateway gateway, SchemaRegistryService registry, Validator validator,
                                   Clock clock, @Value("${querysense.intent.max-results}") int maxResults) {
        this.gateway = gateway;
        this.registry = registry;
        this.validator = new IntentValidator(registry, validator, maxResults);
        this.clock = clock;
        this.maxResults = maxResults;
    }

    public IntentAnalysis extract(String question) {
        if (question == null || question.isBlank() || question.length() > 8_000) {
            throw IntentValidator.invalid();
        }
        if (GENERIC_ANALYTICS_REQUEST.matcher(question.strip()).matches()) {
            return revalidate(new QueryIntent(null, null, null, List.of(), List.of(),
                    null, null, null, null), List.of());
        }
        if (isMonthlyRevenueRequest(question)) {
            var period = IntentTimeResolver.resolve("LAST_MONTH", null, null, null,
                    registry.businessTimezone(), clock.instant());
            return revalidate(new QueryIntent(QueryOperation.AGGREGATION, "orders", "REVENUE",
                    List.of(), List.of(), period, null, null, null), List.of());
        }
        if (isYearlyOrderTrendRequest(question)) {
            var period = IntentTimeResolver.resolve("THIS_YEAR", null, null, null,
                    registry.businessTimezone(), clock.instant());
            return revalidate(new QueryIntent(QueryOperation.TREND, "orders", "ORDER_COUNT",
                    List.of("MONTH"), List.of(), period, null, null, Math.min(12, maxResults)), List.of());
        }
        var recentOrders = RecentOrderRequest.limit(question);
        if (recentOrders.isPresent()) {
            return revalidate(new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                    null, null, SortDirection.DESC, recentOrders.getAsInt()), List.of());
        }
        var receivedAt = clock.instant();
        var matches = registry.link(question);
        var request = new LlmRequest(LlmRequest.Template.INTENT_EXTRACTION_V1, question, context(matches));
        try {
            return validator.validate(gateway.generateStructured(request, IntentProposal.class).value(), matches, receivedAt);
        } catch (LlmException exception) {
            if (exception.reason() == LlmException.Reason.INVALID_RESPONSE) {
                throw IntentValidator.invalid();
            }
            throw exception;
        }
    }

    public static boolean isMonthlyRevenueRequest(String question) {
        return MONTHLY_REVENUE_REQUEST.matcher(question.strip()).matches();
    }

    public static boolean isYearlyOrderTrendRequest(String question) {
        return YEARLY_ORDER_TREND_REQUEST.matcher(question.strip()).matches();
    }

    /** Reuses the extraction validator after an internal, typed intent patch. */
    public IntentAnalysis revalidate(QueryIntent intent, List<AmbiguityCandidate> pending) {
        var filters = intent.filters().stream().map(filter -> new IntentProposal.Filter(
                filter.column().table() + "." + filter.column().column(), filter.operator(),
                filter.values().stream().<JsonNode>map(value -> switch (value) {
                    case QueryFilter.Text text -> TextNode.valueOf(text.value());
                    case QueryFilter.Number number -> DecimalNode.valueOf(number.value());
                }).toList())).toList();
        var proposal = new IntentProposal(true, intent.operation(), intent.entity(), intent.metric(),
                intent.dimensions(), filters, null, null, intent.sortDirection(), intent.limit(),
                pending.stream().map(candidate -> new IntentProposal.Ambiguity(candidate.field(), candidate.candidates()))
                        .toList());
        return validator.validateResolved(proposal, List.of(), intent.timeRange(), intent.comparisonTimeRange());
    }

    private String context(List<SynonymMatch> matches) {
        var text = new StringBuilder("Approved entities and filter columns (table.column; timestamps use periods):\n");
        var schema = registry.schema();
        schema.tables().values().stream().sorted(Comparator.comparing(Table::name)).forEach(table -> {
            text.append(table.name()).append(": ");
            table.columns().values().stream().sorted(Comparator.comparing(Column::name))
                    .forEach(column -> text.append(column.name()).append(' ').append(column.type()).append("; "));
            text.append('\n');
        });
        text.append("Approved foreign key paths: ").append(schema.relationships()).append('\n');
        text.append("Dimension IDs: ").append(new TreeSet<>(registry.dimensions().keySet())).append('\n');
        text.append("Metric IDs, grains and compatible dimensions:\n");
        registry.metrics().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                .forEach(entry -> text.append(entry.getKey()).append(' ')
                        .append(entry.getValue().grain()).append(' ')
                        .append(new TreeSet<>(entry.getValue().dimensions())).append('\n'));
        var linkedMetrics = new TreeMap<String, Set<String>>();
        for (var match : matches) {
            match.metrics().forEach(id -> linkedMetrics.put(id, Set.of()));
            text.append("Lexical candidates: metrics=").append(new TreeSet<>(match.metrics()))
                    .append(" dimensions=").append(new TreeSet<>(match.dimensions())).append('\n');
        }
        text.append(registry.promptContext(linkedMetrics));
        return text.append("Maximum explicit limit: ").append(maxResults).toString();
    }
}

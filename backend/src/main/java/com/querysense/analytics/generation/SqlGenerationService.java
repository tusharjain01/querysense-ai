package com.querysense.analytics.generation;

import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.QueryFilter;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.semantic.SemanticDefinitions.Calculation;
import com.querysense.analytics.semantic.SemanticDefinitions.DimensionKind;
import com.querysense.analytics.semantic.SemanticDefinitions.MetricPlan;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmException;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import com.querysense.llm.LlmResult;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Generates schema-grounded, parameterized PostgreSQL SELECT candidates from
 * fully resolved and validated {@link QueryIntent} objects.
 * <p>
 * Does not execute SQL or connect to the analytics data source; generated queries
 * must pass independent AST validation in Phase 11 before execution.
 */
@Service
@Profile("!smoke")
public class SqlGenerationService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SqlGenerationService.class);
    private static final Pattern NAMED_PARAM = Pattern.compile("(?<!:):([a-z][a-z0-9_]*)");
    private static final Pattern ANALYTICS_COLUMN = Pattern.compile("\\banalytics\\.([a-z][a-z0-9_]*)\\.([a-z][a-z0-9_]*)\\b");
    private static final Pattern ANALYTICS_TABLE = Pattern.compile("\\banalytics\\.([a-z][a-z0-9_]*)\\b");
    private static final Pattern FORBIDDEN_SCHEMA = Pattern.compile("\\b(ecommerce|app|pg_catalog|information_schema)\\.");
    private static final Pattern FORBIDDEN_KEYWORDS = Pattern.compile(
            "\\b(insert|update|delete|drop|alter|create|truncate|grant|revoke|execute|copy|call|merge|replace|into|union|intersect|except|pg_sleep)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern UNQUALIFIED_FROM_OR_JOIN = Pattern.compile(
            "\\b(?:from|join)\\s+(?!\\(|analytics\\.)([a-z_][a-z0-9_]*)\\b",
            Pattern.CASE_INSENSITIVE);

    private final LlmGateway gateway;
    private final SchemaRegistryService registry;
    private final IntentExtractionService intentExtraction;
    private final Validator validator;
    private final int maxResults;

    public SqlGenerationService(LlmGateway gateway, SchemaRegistryService registry,
                                IntentExtractionService intentExtraction, Validator validator,
                                @Value("${querysense.intent.max-results}") int maxResults) {
        this.gateway = gateway;
        this.registry = registry;
        this.intentExtraction = intentExtraction;
        this.validator = validator;
        this.maxResults = maxResults;
    }

    public GeneratedQuery generate(ClarificationResolution resolution) {
        if (resolution == null) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        QueryIntent intent;
        try {
            intent = resolution.requireCompleteIntent();
        } catch (IllegalStateException exception) {
            throw new ApiException(ErrorCode.INVALID_INTENT, exception);
        }
        return generate(intent);
    }

    public record GenerationResult(GeneratedQuery query, LlmResult.Usage usage, boolean usedModel) {}

    public GeneratedQuery generate(QueryIntent intent) {
        return generateWithUsage(intent, null).query();
    }

    public GenerationResult generateWithUsage(QueryIntent intent) {
        return generateWithUsage(intent, null);
    }

    public GenerationResult repairWithUsage(QueryIntent intent, String sanitizedError) {
        if (sanitizedError == null || sanitizedError.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        String safeHint = sanitizedError.replaceAll("[\\r\\n]+", " ");
        if (safeHint.length() > 200) {
            safeHint = safeHint.substring(0, 200);
        }
        return generateWithUsage(intent, safeHint);
    }

    private GenerationResult generateWithUsage(QueryIntent intent, String repairHint) {
        if (intent == null || intent.operation() == null) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        IntentAnalysis revalidated = intentExtraction.revalidate(intent, List.of());
        if (revalidated.status() != IntentAnalysis.Status.CLEAR || revalidated.intent() == null) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        QueryIntent validated = revalidated.intent();

        if ((validated.operation() == QueryOperation.LIST || validated.operation() == QueryOperation.RANKING)
                && validated.limit() == null) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        if (validated.recentOrderList()) {
            var parameters = new ArrayList<QueryParameter>();
            parameters.add(QueryParameter.integer("limit", validated.limit()));
            String datePredicate = "";
            if (validated.timeRange() != null) {
                parameters.add(QueryParameter.timestamp("time_start", validated.timeRange().startInclusive()));
                parameters.add(QueryParameter.timestamp("time_end", validated.timeRange().endExclusive()));
                datePredicate = """
                        WHERE analytics.orders.order_date >= :time_start
                          AND analytics.orders.order_date < :time_end
                        """;
            }
            var query = new GeneratedQuery("""
                    SELECT analytics.orders.order_id, analytics.orders.customer_id, analytics.orders.order_date,
                           analytics.orders.status, analytics.orders.total_amount
                    FROM analytics.orders
                    %sORDER BY analytics.orders.order_date DESC, analytics.orders.order_id DESC
                    LIMIT :limit
                    """.formatted(datePredicate).strip(), parameters,
                    List.of("Ordered by most recent order date, with order ID breaking ties."), validated);
            return new GenerationResult(query, new LlmResult.Usage(null, null, null), false);
        }

        // Resolve approved grain, joins, and allowed tables.
        String grain;
        MetricPlan metricPlan = null;
        Set<String> allowedTables = new LinkedHashSet<>();
        if (validated.operation() == QueryOperation.LIST) {
            grain = validated.entity();
            allowedTables.add(grain);
        } else {
            metricPlan = registry.resolve(validated.metric(), Set.copyOf(intent.dimensions()));
            grain = metricPlan.metric().grain();
            allowedTables.add(grain);
            metricPlan.joins().forEach(join -> {
                allowedTables.add(join.foreignKey().table());
                allowedTables.add(join.primaryKey().table());
            });
        }
        for (var filter : validated.filters()) {
            registry.resolveColumn(grain, filter.column());
            allowedTables.add(filter.column().table());
        }

        // Build canonical typed parameter bindings from validated intent & metric plan.
        List<QueryParameter> parameters = new ArrayList<>();
        List<String> systemAssumptions = new ArrayList<>();
        Map<String, String> parameterSpecs = new LinkedHashMap<>();
        buildParameters(validated, metricPlan, parameters, parameterSpecs, systemAssumptions);

        if (validated.datedOrderRevenue() || validated.monthlyOrderTrend()) {
            boolean trend = validated.monthlyOrderTrend();
            var calculation = trend ? Calculation.COUNT_DISTINCT : Calculation.SUM;
            var metric = metricPlan.metric();
            var orderDate = new ColumnRef("orders", "order_date");
            boolean validMonthlyDimension = metricPlan.dimensions().size() == 1
                    && metricPlan.dimensions().getFirst().kind() == DimensionKind.MONTH
                    && orderDate.equals(metricPlan.dimensions().getFirst().column());
            if (!"orders".equals(metric.grain())
                    || metric.calculation() != calculation
                    || metric.operands().size() != 1 || !"orders".equals(metric.operands().getFirst().table())
                    || trend && !validMonthlyDimension
                    || !metricPlan.joins().isEmpty()
                    || metric.requiredFilters().stream().anyMatch(filter -> !"orders".equals(filter.column().table()))) {
                throw new ApiException(ErrorCode.INVALID_INTENT);
            }
            var sql = new StringBuilder("SELECT ");
            if (trend) {
                sql.append("date_trunc('month', analytics.orders.order_date AT TIME ZONE '")
                        .append(metricPlan.businessTimezone().getId()).append("') AS period, COUNT(DISTINCT ")
                        .append(metric.operands().getFirst()).append(") AS order_count");
            } else {
                sql.append("SUM(").append(metric.operands().getFirst()).append(") AS revenue");
            }
            sql.append(" FROM analytics.orders")
                    .append(" WHERE analytics.orders.order_date >= :time_start AND analytics.orders.order_date < :time_end");
            for (int i = 0; i < metric.requiredFilters().size(); i++) {
                sql.append(" AND ").append(metric.requiredFilters().get(i).column()).append(" = :req_status_").append(i);
            }
            if (trend) {
                sql.append(" GROUP BY period ORDER BY period ASC LIMIT :limit");
            }
            return new GenerationResult(new GeneratedQuery(sql.toString(), parameters, systemAssumptions, validated),
                    new LlmResult.Usage(null, null, null), false);
        }

        String context = buildTrustedContext(validated, metricPlan, grain, allowedTables, parameterSpecs);
        if (repairHint != null) {
            context = context + "Repair instruction: Previous SQL failed with syntax/structure error ("
                    + repairHint + "). Fix the SQL syntax while keeping all required parameters and approved views.\n";
        }
        String summary = buildIntentSummary(validated);

        com.querysense.llm.LlmResult<SqlProposal> llmResult;
        try {
            llmResult = gateway.generateStructured(
                    new LlmRequest(LlmRequest.Template.SQL_GENERATION_V1, summary, context),
                    SqlProposal.class);
        } catch (LlmException exception) {
            ErrorCode code = ErrorCode.fromLlmFailure(exception);
            throw new ApiException(code, exception);
        }

        SqlProposal proposal = llmResult.value();
        validateProposal(proposal, validated, allowedTables, parameters);

        List<String> allAssumptions = new ArrayList<>(systemAssumptions);
        allAssumptions.addAll(proposal.assumptions());
        var generated = new GeneratedQuery(proposal.sql().strip(), parameters, allAssumptions, validated);
        return new GenerationResult(generated, llmResult.usage(), true);
    }

    private void buildParameters(QueryIntent intent, MetricPlan plan,
                                 List<QueryParameter> parameters,
                                 Map<String, String> specs,
                                 List<String> assumptions) {
        if (plan != null) {
            var required = plan.metric().requiredFilters();
            for (int i = 0; i < required.size(); i++) {
                String name = "req_status_" + i;
                var filter = required.get(i);
                parameters.add(QueryParameter.text(name, filter.value()));
                specs.put(name, filter.column() + " = :" + name + " (TEXT)");
                assumptions.add("Filtered to " + filter.column() + " = " + filter.value());
            }
        }

        for (int i = 0; i < intent.filters().size(); i++) {
            String name = "filter_" + i;
            QueryFilter filter = intent.filters().get(i);
            parameters.add(toQueryParameter(name, filter));
            specs.put(name, filter.column() + " " + filter.operator() + " :" + name);
        }

        if (intent.timeRange() != null) {
            parameters.add(QueryParameter.timestamp("time_start", intent.timeRange().startInclusive()));
            parameters.add(QueryParameter.timestamp("time_end", intent.timeRange().endExclusive()));
            specs.put("time_start", "TIMESTAMPTZ inclusive start");
            specs.put("time_end", "TIMESTAMPTZ exclusive end");
        }

        if (intent.comparisonTimeRange() != null) {
            parameters.add(QueryParameter.timestamp("comp_start", intent.comparisonTimeRange().startInclusive()));
            parameters.add(QueryParameter.timestamp("comp_end", intent.comparisonTimeRange().endExclusive()));
            specs.put("comp_start", "TIMESTAMPTZ comparison inclusive start");
            specs.put("comp_end", "TIMESTAMPTZ comparison exclusive end");
        }

        if (isRowReturning(intent.operation())) {
            int limit = intent.limit() != null ? intent.limit() : maxResults;
            if (intent.limit() == null) {
                assumptions.add("Applied safe row limit of " + limit);
            }
            parameters.add(QueryParameter.integer("limit", limit));
            specs.put("limit", "INTEGER row limit");
        }
    }

    private static QueryParameter toQueryParameter(String name, QueryFilter filter) {
        var values = filter.values();
        if (values.size() > 1 || filter.operator() == com.querysense.analytics.intent.FilterOperator.IN) {
            if (values.getFirst() instanceof QueryFilter.Text) {
                return QueryParameter.textList(name, values.stream()
                        .map(v -> ((QueryFilter.Text) v).value()).toList());
            }
            return QueryParameter.numberList(name, values.stream()
                    .map(v -> ((QueryFilter.Number) v).value()).toList());
        }
        return switch (values.getFirst()) {
            case QueryFilter.Text text -> QueryParameter.text(name, text.value());
            case QueryFilter.Number number -> QueryParameter.number(name, number.value());
        };
    }

    private String buildTrustedContext(QueryIntent intent, MetricPlan plan, String grain,
                                       Set<String> allowedTables, Map<String, String> parameterSpecs) {
        var sb = new StringBuilder();
        sb.append("Operation: ").append(intent.operation()).append('\n');
        sb.append("Primary grain: analytics.").append(grain).append('\n');
        sb.append("Allowed views: ").append(new TreeSet<>(allowedTables)).append('\n');
        sb.append("Business timezone: ").append(registry.businessTimezone()).append('\n');

        if (plan != null) {
            sb.append(registry.promptContext(Map.of(plan.metric().id(), Set.copyOf(intent.dimensions()))));
        } else {
            var table = registry.schema().tables().get(grain);
            sb.append("analytics.").append(grain).append(" columns: ")
                    .append(new TreeSet<>(table.columns().keySet())).append('\n');
        }

        if (intent.operation() == QueryOperation.RANKING && intent.sortDirection() != null) {
            sb.append("Required ranking sort direction: ").append(intent.sortDirection())
                    .append(" with deterministic tie-breaker\n");
        }
        if (isRowReturning(intent.operation())) {
            sb.append("Required SQL clause: LIMIT :limit\n");
        }

        if (intent.timeRange() != null) {
            sb.append("The user requested a date window. Join the approved analytics.orders view when the grain "
                    + "is not orders. Apply both date bounds to orders.order_date: "
                    + "order_date >= :time_start AND order_date < :time_end. "
                    + "Use the qualified column name or its table alias.\n");
        }
        if (intent.comparisonTimeRange() != null) {
            sb.append("For the comparison window use orders.order_date >= :comp_start "
                    + "AND orders.order_date < :comp_end. Keep the two windows as separate comparisons.\n");
        }

        sb.append("Required named parameters:\n");
        parameterSpecs.forEach((name, desc) -> sb.append("  :").append(name).append(" -> ").append(desc).append('\n'));
        return sb.toString();
    }

    private static String buildIntentSummary(QueryIntent intent) {
        var sb = new StringBuilder("operation=").append(intent.operation());
        if (intent.entity() != null) sb.append(", entity=").append(intent.entity());
        if (intent.metric() != null) sb.append(", metric=").append(intent.metric());
        if (!intent.dimensions().isEmpty()) sb.append(", dimensions=").append(intent.dimensions());
        if (intent.sortDirection() != null) sb.append(", sort=").append(intent.sortDirection());
        if (intent.limit() != null) sb.append(", limit=").append(intent.limit());
        return sb.toString();
    }

    private void validateProposal(SqlProposal proposal, QueryIntent intent,
                                  Set<String> allowedTables, List<QueryParameter> expectedParams) {
        if (proposal == null || !validator.validate(proposal).isEmpty()) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        String sql = proposal.sql().strip();
        String lower = sql.toLowerCase(Locale.ROOT);

        if (!(lower.startsWith("select ") || lower.startsWith("with "))) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        if (sql.contains(";") || sql.contains("--") || sql.contains("/*") || sql.contains("*/")) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
        if (FORBIDDEN_SCHEMA.matcher(lower).find()
                || FORBIDDEN_KEYWORDS.matcher(lower).find()
                || UNQUALIFIED_FROM_OR_JOIN.matcher(lower).find()) {
            log.atWarn().log("sql.generation.rejected_forbidden_or_unqualified");
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }

        // Verify all analytics.<table> and analytics.<table>.<column> references are allowed.
        var schema = registry.schema();
        Matcher tableMatcher = ANALYTICS_TABLE.matcher(lower);
        boolean foundTable = false;
        while (tableMatcher.find()) {
            foundTable = true;
            String table = tableMatcher.group(1);
            if (!allowedTables.contains(table) || !schema.tables().containsKey(table)) {
                throw new ApiException(ErrorCode.INVALID_INTENT);
            }
        }
        if (!foundTable) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }

        Matcher colMatcher = ANALYTICS_COLUMN.matcher(lower);
        while (colMatcher.find()) {
            String table = colMatcher.group(1);
            String column = colMatcher.group(2);
            var tableDef = schema.tables().get(table);
            if (tableDef == null || !tableDef.columns().containsKey(column)) {
                throw new ApiException(ErrorCode.INVALID_INTENT);
            }
        }

        // Verify named parameters match the application-bound parameter set exactly.
        Set<String> sqlParams = new LinkedHashSet<>();
        Matcher paramMatcher = NAMED_PARAM.matcher(lower);
        while (paramMatcher.find()) {
            sqlParams.add(paramMatcher.group(1));
        }
        Set<String> expectedNames = expectedParams.stream().map(QueryParameter::name)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (!sqlParams.equals(expectedNames)) {
            log.atWarn().addKeyValue("expected", expectedNames).addKeyValue("actualCount", sqlParams.size())
                    .log("sql.generation.parameter_mismatch");
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }

        // Verify ranking sort and row-returning limit.
        if (intent.operation() == QueryOperation.RANKING) {
            int orderByIdx = lower.lastIndexOf("order by");
            if (orderByIdx < 0) {
                throw new ApiException(ErrorCode.INVALID_INTENT);
            }
            String orderByClause = lower.substring(orderByIdx);
            if (intent.sortDirection() != null
                    && !Pattern.compile("\\b" + intent.sortDirection().name().toLowerCase(Locale.ROOT) + "\\b")
                            .matcher(orderByClause).find()) {
                throw new ApiException(ErrorCode.INVALID_INTENT);
            }
        }
        if (isRowReturning(intent.operation()) && !Pattern.compile("\\blimit\\s+:limit\\b").matcher(lower).find()) {
            throw new ApiException(ErrorCode.INVALID_INTENT);
        }
    }

    private static boolean isRowReturning(QueryOperation operation) {
        return operation == QueryOperation.LIST
                || operation == QueryOperation.RANKING
                || operation == QueryOperation.DISTRIBUTION
                || operation == QueryOperation.TREND
                || operation == QueryOperation.COMPARISON;
    }
}

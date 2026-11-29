package com.querysense.analytics.validation;

import com.querysense.analytics.generation.GeneratedQuery;
import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.CaseExpression;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.NotExpression;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.TimezoneExpression;
import net.sf.jsqlparser.expression.WhenClause;
import net.sf.jsqlparser.expression.operators.arithmetic.Addition;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.expression.operators.arithmetic.Multiplication;
import net.sf.jsqlparser.expression.operators.arithmetic.Subtraction;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.conditional.OrExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.GreaterThan;
import net.sf.jsqlparser.expression.operators.relational.GreaterThanEquals;
import net.sf.jsqlparser.expression.operators.relational.InExpression;
import net.sf.jsqlparser.expression.operators.relational.IsNullExpression;
import net.sf.jsqlparser.expression.operators.relational.MinorThan;
import net.sf.jsqlparser.expression.operators.relational.MinorThanEquals;
import net.sf.jsqlparser.expression.operators.relational.NotEqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.OrderByElement;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.SelectItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * Fail-closed SQL AST policy validator powered by JSqlParser.
 * <p>
 * Parses the complete SQL AST, permits exactly one read-only {@link PlainSelect}
 * against approved {@code analytics.*} views, enforces allowlisted functions,
 * named parameters, grain-safe joins, row limits, and complexity caps, and is
 * the sole producer of {@link ValidatedQuery}.
 */
@Service
@Profile("!smoke")
@EnableConfigurationProperties(SqlValidationSettings.class)
public class SqlValidationService {
    private static final Logger log = LoggerFactory.getLogger(SqlValidationService.class);
    private static final Pattern SAFE_ALIAS = Pattern.compile("[a-z][a-z0-9_]*");
    private static final Set<String> ALLOWED_FUNCTIONS = Set.of(
            "sum", "count", "avg", "min", "max", "date_trunc", "coalesce", "round");
    private static final Set<String> ALLOWED_TRUNC_UNITS = Set.of("day", "week", "month", "year");

    private final SchemaRegistryService registry;
    private final IntentExtractionService intentExtraction;
    private final SqlValidationSettings settings;
    private final int maxResults;
    private final MeterRegistry meters;

    public SqlValidationService(SchemaRegistryService registry,
                                IntentExtractionService intentExtraction,
                                SqlValidationSettings settings,
                                int maxResults) {
        this(registry, intentExtraction, settings, maxResults, new SimpleMeterRegistry());
    }

    @Autowired
    public SqlValidationService(SchemaRegistryService registry,
                                IntentExtractionService intentExtraction,
                                SqlValidationSettings settings,
                                @Value("${querysense.intent.max-results}") int maxResults,
                                MeterRegistry meters) {
        this.registry = registry;
        this.intentExtraction = intentExtraction;
        this.settings = settings;
        this.maxResults = maxResults;
        this.meters = meters;
    }

    public ValidatedQuery validate(GeneratedQuery generated) {
        try {
            return validateInternal(generated);
        } catch (ApiException exception) {
            meters.counter("querysense.sql.validation.failures",
                    "reason", exception.code().name().toLowerCase(Locale.ROOT)).increment();
            throw exception;
        }
    }

    private ValidatedQuery validateInternal(GeneratedQuery generated) {
        if (generated == null || generated.sql().isBlank() || generated.sql().contains("--")
                || generated.sql().contains("/*") || generated.sql().contains("*/")) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        QueryIntent intent = revalidateIntent(generated.intent());
        if (generated.parameters().size() > settings.maxParameters()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }

        Set<String> allowedTables = resolveAllowedTables(intent);
        Map<String, QueryParameter> expectedParams = indexParameters(generated.parameters());

        PlainSelect select = parseSingleSelect(generated.sql());
        rejectUnsupportedSelectClauses(select);

        var ctx = new ValidationContext(allowedTables);
        validateFromAndJoins(select, ctx);
        validateSelectItems(select, ctx);
        validateWhere(select, ctx);
        validateSingleDateWindow(select.getWhere(), intent, expectedParams, ctx);
        validateGroupBy(select, ctx);
        validateHaving(select, ctx);
        validateOrderBy(select, intent, ctx);
        validateLimit(select, intent, expectedParams, ctx);

        if (!ctx.seenParameters.equals(expectedParams.keySet())) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }

        return new ValidatedQuery(generated.sql().strip(), generated.parameters(),
                generated.assumptions(), intent);
    }

    private QueryIntent revalidateIntent(QueryIntent intent) {
        if (intent == null || intent.operation() == null) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        IntentAnalysis analysis = intentExtraction.revalidate(intent, List.of());
        if (analysis.status() != IntentAnalysis.Status.CLEAR || analysis.intent() == null) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        return analysis.intent();
    }

    private Set<String> resolveAllowedTables(QueryIntent intent) {
        Set<String> allowed = new LinkedHashSet<>();
        String grain;
        if (intent.operation() == QueryOperation.LIST) {
            grain = intent.entity();
            allowed.add(grain);
        } else {
            try {
                var plan = registry.resolve(intent.metric(), Set.copyOf(intent.dimensions()));
                grain = plan.metric().grain();
                allowed.add(grain);
                plan.joins().forEach(join -> {
                    allowed.add(join.foreignKey().table());
                    allowed.add(join.primaryKey().table());
                });
            } catch (IllegalArgumentException exception) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION, exception);
            }
        }
        for (var filter : intent.filters()) {
            try {
                registry.resolveColumn(grain, filter.column());
                allowed.add(filter.column().table());
            } catch (IllegalArgumentException exception) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION, exception);
            }
        }
        return Set.copyOf(allowed);
    }

    private Map<String, QueryParameter> indexParameters(List<QueryParameter> parameters) {
        Map<String, QueryParameter> map = new HashMap<>();
        for (QueryParameter param : parameters) {
            if (param == null || !SAFE_ALIAS.matcher(param.name()).matches()) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            if (map.putIfAbsent(param.name(), param) != null) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
        }
        return map;
    }

    private PlainSelect parseSingleSelect(String sql) {
        Statements statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(sql);
        } catch (JSQLParserException exception) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION, exception);
        }
        List<Statement> list = statements.getStatements();
        if (list == null || list.size() != 1 || !(list.getFirst() instanceof PlainSelect plain)) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        return plain;
    }

    private static void rejectUnsupportedSelectClauses(PlainSelect select) {
        if ((select.getWithItemsList() != null && !select.getWithItemsList().isEmpty())
                || (select.getIntoTables() != null && !select.getIntoTables().isEmpty())
                || select.getIntoTempTable() != null
                || select.getMySqlSelectIntoClause() != null
                || select.getForUpdateTable() != null
                || select.getForMode() != null
                || select.getForXmlPath() != null
                || select.getWait() != null
                || select.getTop() != null
                || select.getSkip() != null
                || select.getFirst() != null
                || select.getFetch() != null
                || select.getOffset() != null
                || select.getQualify() != null
                || select.getPreWhere() != null
                || select.getSampleClause() != null
                || (select.getLateralViews() != null && !select.getLateralViews().isEmpty())) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        if (select.getDistinct() != null
                && select.getDistinct().getOnSelectItems() != null
                && !select.getDistinct().getOnSelectItems().isEmpty()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private void validateFromAndJoins(PlainSelect select, ValidationContext ctx) {
        FromItem from = select.getFromItem();
        if (!(from instanceof Table fromTable)) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        registerTable(fromTable, ctx);

        List<Join> joins = select.getJoins();
        if (joins == null || joins.isEmpty()) {
            return;
        }
        if (joins.size() > settings.maxJoins()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        for (Join join : joins) {
            if (join.isCross() || join.isNatural() || join.isSimple()
                    || join.isFull() || join.isRight()
                    || (join.getUsingColumns() != null && !join.getUsingColumns().isEmpty())
                    || join.getOnExpressions() == null || join.getOnExpressions().size() != 1
                    || !(join.getRightItem() instanceof Table joinTable)) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            registerTable(joinTable, ctx);
            validateExpression(join.getOnExpressions().iterator().next(), ctx, true, false, 0);
        }
    }

    private void registerTable(Table table, ValidationContext ctx) {
        String schema = table.getSchemaName();
        String name = table.getName();
        if (schema == null || !"analytics".equalsIgnoreCase(schema)
                || name == null || !ctx.allowedTables.contains(name.toLowerCase(Locale.ROOT))
                || !registry.schema().tables().containsKey(name.toLowerCase(Locale.ROOT))) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        String canonical = name.toLowerCase(Locale.ROOT);
        String alias = table.getAlias() != null ? table.getAlias().getName() : null;
        if (alias != null) {
            if (!SAFE_ALIAS.matcher(alias).matches()
                    || ctx.aliasToTable.putIfAbsent(alias.toLowerCase(Locale.ROOT), canonical) != null) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
        } else {
            ctx.aliasToTable.putIfAbsent(canonical, canonical);
        }
        ctx.referencedTables.add(canonical);
    }

    private void validateSelectItems(PlainSelect select, ValidationContext ctx) {
        List<SelectItem<?>> items = select.getSelectItems();
        if (items == null || items.isEmpty() || items.size() > settings.maxSelectItems()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        for (SelectItem<?> item : items) {
            Expression expr = item.getExpression();
            if (expr == null || expr instanceof AllColumns || expr instanceof AllTableColumns) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            validateExpression(expr, ctx, false, false, 0);
            if (item.getAlias() != null) {
                String alias = item.getAlias().getName();
                if (alias == null || !SAFE_ALIAS.matcher(alias).matches()) {
                    throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
                }
                ctx.outputAliases.add(alias.toLowerCase(Locale.ROOT));
            }
        }
    }

    private void validateWhere(PlainSelect select, ValidationContext ctx) {
        if (select.getWhere() != null) {
            validateExpression(select.getWhere(), ctx, true, false, 0);
        }
    }

    private static void validateSingleDateWindow(Expression where, QueryIntent intent,
                                                 Map<String, QueryParameter> parameters, ValidationContext ctx) {
        var window = intent.timeRange();
        if (window == null || intent.comparisonTimeRange() != null) {
            return;
        }
        if (!QueryParameter.timestamp("time_start", window.startInclusive()).equals(parameters.get("time_start"))
                || !QueryParameter.timestamp("time_end", window.endExclusive()).equals(parameters.get("time_end"))
                || !containsDateBound(where, ctx, "time_start")
                || !containsDateBound(where, ctx, "time_end")) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private static boolean containsDateBound(Expression predicate, ValidationContext ctx, String parameterName) {
        if (predicate instanceof Parenthesis parenthesis) {
            return containsDateBound(parenthesis.getExpression(), ctx, parameterName);
        }
        if (predicate instanceof ParenthesedExpressionList<?> list && list.size() == 1) {
            return containsDateBound(list.getFirst(), ctx, parameterName);
        }
        if (predicate instanceof AndExpression and) {
            return containsDateBound(and.getLeftExpression(), ctx, parameterName)
                    || containsDateBound(and.getRightExpression(), ctx, parameterName);
        }
        boolean start = "time_start".equals(parameterName);
        if (predicate instanceof BinaryExpression comparison) {
            if (start && comparison instanceof GreaterThanEquals || !start && comparison instanceof MinorThan) {
                return isOrderDateBound(comparison.getLeftExpression(), comparison.getRightExpression(), ctx, parameterName);
            }
            if (start && comparison instanceof MinorThanEquals || !start && comparison instanceof GreaterThan) {
                return isOrderDateBound(comparison.getRightExpression(), comparison.getLeftExpression(), ctx, parameterName);
            }
        }
        return false;
    }

    private static boolean isOrderDateBound(Expression column, Expression parameter, ValidationContext ctx,
                                            String parameterName) {
        if (!(column instanceof Column date) || !"order_date".equalsIgnoreCase(date.getColumnName())
                || !(parameter instanceof JdbcNamedParameter named) || !parameterName.equals(named.getName())) {
            return false;
        }
        var table = date.getTable();
        if (table == null || table.getName() == null) {
            return ctx.referencedTables.equals(Set.of("orders"));
        }
        return "orders".equals(ctx.aliasToTable.get(table.getName().toLowerCase(Locale.ROOT)));
    }

    private void validateGroupBy(PlainSelect select, ValidationContext ctx) {
        if (select.getGroupBy() == null || select.getGroupBy().getGroupByExpressionList() == null) {
            return;
        }
        for (Object exprObj : select.getGroupBy().getGroupByExpressionList()) {
            if (exprObj instanceof ExpressionList<?> list) {
                for (Expression inner : list) {
                    validateExpression(inner, ctx, false, true, 0);
                }
            } else if (exprObj instanceof Expression expr) {
                validateExpression(expr, ctx, false, true, 0);
            } else {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
        }
    }

    private void validateHaving(PlainSelect select, ValidationContext ctx) {
        if (select.getHaving() != null) {
            validateExpression(select.getHaving(), ctx, true, true, 0);
        }
    }

    private void validateOrderBy(PlainSelect select, QueryIntent intent, ValidationContext ctx) {
        List<OrderByElement> orderBy = select.getOrderByElements();
        if (intent.operation() == QueryOperation.RANKING && (orderBy == null || orderBy.isEmpty())) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        if (orderBy == null || orderBy.isEmpty()) {
            return;
        }
        boolean matchedSortDir = false;
        for (OrderByElement element : orderBy) {
            validateExpression(element.getExpression(), ctx, false, true, 0);
            if (intent.operation() == QueryOperation.RANKING && intent.sortDirection() != null) {
                boolean isAsc = element.isAsc();
                if ((intent.sortDirection().name().equals("ASC") && isAsc)
                        || (intent.sortDirection().name().equals("DESC") && !isAsc)) {
                    matchedSortDir = true;
                }
            }
        }
        if (intent.operation() == QueryOperation.RANKING
                && intent.sortDirection() != null && !matchedSortDir) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private void validateLimit(PlainSelect select, QueryIntent intent,
                               Map<String, QueryParameter> expectedParams,
                               ValidationContext ctx) {
        Limit limit = select.getLimit();
        boolean rowReturning = isRowReturning(intent.operation());
        if (rowReturning && limit == null) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        if (limit == null) {
            return;
        }
        if (limit.getOffset() != null || limit.isLimitAll() || limit.isLimitNull()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        Expression rowCount = limit.getRowCount();
        if (rowCount instanceof JdbcNamedParameter named) {
            String name = named.getName();
            QueryParameter param = expectedParams.get(name);
            if (param == null || param.type() != QueryParameter.ParameterType.INTEGER
                    || !(param.value() instanceof Integer val) || val < 1 || val > maxResults) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            ctx.seenParameters.add(name);
        } else if (rowCount instanceof LongValue val) {
            if (val.getValue() < 1 || val.getValue() > maxResults) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
        } else {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private void validateExpression(Expression expr, ValidationContext ctx,
                                    boolean inPredicate, boolean allowOutputAlias, int depth) {
        if (expr == null || depth > settings.maxExpressionDepth()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        int nextDepth = depth + 1;

        if (expr instanceof Parenthesis p) {
            validateExpression(p.getExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
        } else if (expr instanceof ParenthesedExpressionList<?> pel && pel.size() == 1) {
            validateExpression(pel.getFirst(), ctx, inPredicate, allowOutputAlias, nextDepth);
        } else if (expr instanceof AndExpression || expr instanceof OrExpression) {
            ctx.predicateCount++;
            if (ctx.predicateCount > settings.maxWherePredicates()) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            var bin = (BinaryExpression) expr;
            validateExpression(bin.getLeftExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
            validateExpression(bin.getRightExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
        } else if (expr instanceof NotExpression not) {
            validateExpression(not.getExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
        } else if (expr instanceof EqualsTo || expr instanceof NotEqualsTo
                || expr instanceof GreaterThan || expr instanceof GreaterThanEquals
                || expr instanceof MinorThan || expr instanceof MinorThanEquals) {
            ctx.predicateCount++;
            if (ctx.predicateCount > settings.maxWherePredicates()) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            var bin = (BinaryExpression) expr;
            validateExpression(bin.getLeftExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
            validateExpression(bin.getRightExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
        } else if (expr instanceof InExpression in) {
            ctx.predicateCount++;
            if (ctx.predicateCount > settings.maxWherePredicates()) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            validateExpression(in.getLeftExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
            validateInRight(in.getRightExpression(), ctx, nextDepth);
        } else if (expr instanceof IsNullExpression isNull) {
            validateExpression(isNull.getLeftExpression(), ctx, inPredicate, allowOutputAlias, nextDepth);
        } else if (expr instanceof Addition || expr instanceof Subtraction
                || expr instanceof Multiplication || expr instanceof Division) {
            var bin = (BinaryExpression) expr;
            validateExpression(bin.getLeftExpression(), ctx, false, allowOutputAlias, nextDepth);
            validateExpression(bin.getRightExpression(), ctx, false, allowOutputAlias, nextDepth);
        } else if (expr instanceof Column col) {
            validateColumn(col, ctx, allowOutputAlias);
        } else if (expr instanceof JdbcNamedParameter param) {
            ctx.seenParameters.add(param.getName());
        } else if (expr instanceof Function fn) {
            validateFunction(fn, ctx, allowOutputAlias, nextDepth);
        } else if (expr instanceof TimezoneExpression tz) {
            validateExpression(tz.getLeftExpression(), ctx, false, allowOutputAlias, nextDepth);
            if (tz.getTimezoneExpressions() == null || tz.getTimezoneExpressions().size() != 1
                    || !(tz.getTimezoneExpressions().getFirst() instanceof StringValue zoneVal)
                    || !registry.businessTimezone().getId().equals(zoneVal.getValue())) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
        } else if (expr instanceof CaseExpression caseExpr) {
            if (caseExpr.getSwitchExpression() != null) {
                validateExpression(caseExpr.getSwitchExpression(), ctx, false, allowOutputAlias, nextDepth);
            }
            if (caseExpr.getWhenClauses() == null || caseExpr.getWhenClauses().isEmpty()) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            for (WhenClause when : caseExpr.getWhenClauses()) {
                validateExpression(when.getWhenExpression(), ctx, true, allowOutputAlias, nextDepth);
                validateExpression(when.getThenExpression(), ctx, false, allowOutputAlias, nextDepth);
            }
            if (caseExpr.getElseExpression() != null) {
                validateExpression(caseExpr.getElseExpression(), ctx, false, allowOutputAlias, nextDepth);
            }
        } else if (expr instanceof LongValue || expr instanceof DoubleValue || expr instanceof StringValue) {
            // Raw literals are forbidden inside WHERE/HAVING filter comparisons; use named parameters.
            if (inPredicate) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
        } else {
            // Fail-closed for any unrecognized or unsupported AST expression node.
            log.atWarn().addKeyValue("astNode", expr.getClass().getSimpleName())
                    .log("sql.validation.unsupported_expression");
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private void validateInRight(Expression right, ValidationContext ctx, int depth) {
        if (right instanceof ParenthesedExpressionList<?> list) {
            if (list.size() != 1) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            validateExpression(list.getFirst(), ctx, true, false, depth);
        } else if (right instanceof ExpressionList<?> list) {
            if (list.size() != 1) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            validateExpression(list.getFirst(), ctx, true, false, depth);
        } else if (right instanceof JdbcNamedParameter param) {
            ctx.seenParameters.add(param.getName());
        } else {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private void validateColumn(Column col, ValidationContext ctx, boolean allowOutputAlias) {
        String colName = col.getColumnName() != null ? col.getColumnName().toLowerCase(Locale.ROOT) : null;
        if (colName == null) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        Table tbl = col.getTable();
        if (tbl == null || tbl.getName() == null) {
            if (allowOutputAlias && ctx.outputAliases.contains(colName)) {
                return;
            }
            if (ctx.referencedTables.size() == 1) {
                String singleTable = ctx.referencedTables.iterator().next();
                if (registry.schema().tables().get(singleTable).columns().containsKey(colName)) {
                    return;
                }
            }
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        String schema = tbl.getSchemaName();
        if (schema != null && !"analytics".equalsIgnoreCase(schema)) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        String resolvedTable = ctx.aliasToTable.get(tbl.getName().toLowerCase(Locale.ROOT));
        if (resolvedTable == null) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        var tableDef = registry.schema().tables().get(resolvedTable);
        if (tableDef == null || !tableDef.columns().containsKey(colName)) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
    }

    private void validateFunction(Function fn, ValidationContext ctx, boolean allowOutputAlias, int depth) {
        if (fn.getMultipartName().size() > 1) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        String name = fn.getName() != null ? fn.getName().toLowerCase(Locale.ROOT) : "";
        if (!ALLOWED_FUNCTIONS.contains(name)) {
            log.atWarn().addKeyValue("function", name).log("sql.validation.disallowed_function");
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        var params = fn.getParameters();
        if (params == null || params.isEmpty()) {
            throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
        }
        if ("date_trunc".equals(name)) {
            if (params.size() != 2 || !(params.get(0) instanceof StringValue unit)
                    || !ALLOWED_TRUNC_UNITS.contains(unit.getValue().toLowerCase(Locale.ROOT))) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            validateExpression(params.get(1), ctx, false, allowOutputAlias, depth);
            return;
        }
        for (Expression arg : params) {
            if (arg instanceof AllColumns || arg instanceof AllTableColumns) {
                throw new ApiException(ErrorCode.SQL_POLICY_VIOLATION);
            }
            validateExpression(arg, ctx, false, allowOutputAlias, depth);
        }
    }

    private static boolean isRowReturning(QueryOperation operation) {
        return operation == QueryOperation.LIST
                || operation == QueryOperation.RANKING
                || operation == QueryOperation.DISTRIBUTION
                || operation == QueryOperation.TREND
                || operation == QueryOperation.COMPARISON;
    }

    private static final class ValidationContext {
        final Set<String> allowedTables;
        final Map<String, String> aliasToTable = new HashMap<>();
        final Set<String> referencedTables = new HashSet<>();
        final Set<String> outputAliases = new HashSet<>();
        final Set<String> seenParameters = new LinkedHashSet<>();
        int predicateCount = 0;

        ValidationContext(Set<String> allowedTables) {
            this.allowedTables = allowedTables;
        }
    }
}

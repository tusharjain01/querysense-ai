package com.querysense.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.clarification.ClarificationService;
import com.querysense.analytics.execution.QueryExecutionService;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.analytics.generation.GeneratedQuery;
import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.generation.SqlGenerationService;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.FilterOperator;
import com.querysense.analytics.intent.QueryFilter;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.SortDirection;
import com.querysense.analytics.intent.TimeRange;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.validation.SqlValidationService;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmException;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import com.querysense.llm.LlmResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
class EvaluationPipelines {
    private static final Instant AS_OF = Instant.parse("2026-11-29T00:00:00Z");

    @Bean @Primary
    static Clock fixedEvaluationClock() {
        return Clock.fixed(AS_OF, ZoneOffset.UTC);
    }

    @Bean @Primary
    static MeteredGateway evaluationGateway(@Qualifier("llmGateway") LlmGateway gateway, ObjectMapper mapper) {
        return new MeteredGateway(gateway, mapper);
    }

    private final MeteredGateway gateway;
    private final SchemaRegistryService registry;
    private final IntentExtractionService extraction;
    private final ClarificationService clarification;
    private final SqlGenerationService generation;
    private final SqlValidationService validation;
    private final QueryExecutionService execution;

    EvaluationPipelines(MeteredGateway gateway, SchemaRegistryService registry, IntentExtractionService extraction,
                        ClarificationService clarification, SqlGenerationService generation,
                        SqlValidationService validation, QueryExecutionService execution) {
        this.gateway = gateway;
        this.registry = registry;
        this.extraction = extraction;
        this.clarification = clarification;
        this.generation = generation;
        this.validation = validation;
        this.execution = execution;
    }

    EvaluationReport.CaseOutcome evaluate(EvaluationCase test, boolean enhanced, QueryResult reference) {
        long start = System.nanoTime();
        gateway.beginCase();
        Set<String> questions = new LinkedHashSet<>();
        boolean generated = false;
        boolean valid = false;
        boolean correct = false;
        boolean rejected = false;
        boolean resolved = false;
        boolean quota = false;
        String error = null;
        try {
            GeneratedQuery query;
            if (enhanced) {
                var state = clarification.start(test.question(), extraction.extract(test.question()));
                int answer = 0;
                while (state.status() == ClarificationResolution.Status.QUESTION) {
                    questions.add(state.question().field().name());
                    if (answer >= test.answers().size()) {
                        break;
                    }
                    String input = test.answers().get(answer++);
                    boolean option = state.question().options().stream().anyMatch(choice -> choice.id().equals(input));
                    state = option ? clarification.select(state, input) : clarification.reply(state, input);
                }
                if (state.status() == ClarificationResolution.Status.COMPLETE) {
                    resolved = !questions.isEmpty();
                    query = generation.generate(state);
                } else {
                    query = null;
                    rejected = state.status() == ClarificationResolution.Status.UNSUPPORTED;
                }
            } else {
                var selections = registry.metrics().entrySet().stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, entry -> Set.<String>of()));
                String context = "Evaluation instant: " + AS_OF + "\n" + registry.schema() + "\n"
                        + registry.dimensions() + "\n" + registry.promptContext(selections);
                var draft = gateway.generateStructured(new LlmRequest(LlmRequest.Template.EVALUATION_BASELINE_V1,
                        test.question(), context), DirectProposal.class).value();
                query = draft.toQuery();
                rejected = query == null;
            }
            if (query != null) {
                generated = true;
                var approved = validation.validate(query);
                var actual = execution.execute(approved);
                valid = true;
                correct = reference != null && ResultComparator.matches(actual, reference, test.orderMatters());
            }
        } catch (RequestBudgetExceeded failure) {
            quota = true;
            error = "REQUEST_BUDGET";
        } catch (LlmException failure) {
            quota = failure.reason() == LlmException.Reason.RATE_LIMITED;
            error = failure.reason().name();
        } catch (ApiException failure) {
            rejected = failure.code() == ErrorCode.SQL_POLICY_VIOLATION;
            error = failure.code().name();
        } catch (IllegalArgumentException | NullPointerException | java.time.DateTimeException failure) {
            error = "INVALID_PROPOSAL";
        }
        quota |= gateway.quotaExhausted;
        return new EvaluationReport.CaseOutcome(test.id(), enhanced ? "enhanced" : "baseline", test.category(),
                test.expectedSupported(), generated, valid, correct, rejected, test.expectedAmbiguities(),
                List.copyOf(questions), resolved, Duration.ofNanos(System.nanoTime() - start).toMillis(),
                gateway.caseCalls, gateway.caseTokens, quota, error);
    }

    record DirectProposal(String sql, QueryOperation operation, String entity, String metric, List<String> dimensions,
                          List<DirectFilter> filters,
                          TimeRange timeRange, TimeRange comparisonTimeRange, SortDirection sortDirection, Integer limit,
                          List<Parameter> parameters) {
        GeneratedQuery toQuery() {
            return sql == null ? null : new GeneratedQuery(sql,
                    parameters == null ? List.of() : parameters.stream().map(Parameter::bind).toList(), List.of(),
                    new QueryIntent(operation, entity, metric, dimensions == null ? List.of() : dimensions,
                            filters == null ? List.of() : filters.stream().map(DirectFilter::toFilter).toList(),
                            timeRange, comparisonTimeRange, sortDirection, limit));
        }
    }

    record DirectFilter(String table, String column, FilterOperator operator, List<JsonNode> values) {
        QueryFilter toFilter() {
            return new QueryFilter(new ColumnRef(table, column), operator, values.stream().<QueryFilter.Value>map(value -> {
                if (value.isTextual()) return new QueryFilter.Text(value.textValue());
                if (value.isNumber()) return new QueryFilter.Number(value.decimalValue());
                throw new IllegalArgumentException("Invalid filter value");
            }).toList());
        }
    }

    record Parameter(String name, QueryParameter.ParameterType type, String value, List<String> values) {
        QueryParameter bind() {
            return switch (type) {
                case TEXT -> QueryParameter.text(name, value);
                case NUMBER -> QueryParameter.number(name, new BigDecimal(value));
                case INTEGER -> QueryParameter.integer(name, Integer.parseInt(value));
                case TIMESTAMP -> QueryParameter.timestamp(name, Instant.parse(value));
                case TEXT_LIST -> QueryParameter.textList(name, values);
                case NUMBER_LIST -> QueryParameter.numberList(name, values.stream().map(BigDecimal::new).toList());
            };
        }
    }

    static final class RequestBudgetExceeded extends RuntimeException {}

    static final class MeteredGateway implements LlmGateway {
        private final LlmGateway delegate;
        private final ObjectMapper mapper;
        private final boolean live = Boolean.getBoolean("evaluation.live");
        private final int cap = Integer.getInteger("evaluation.maxRequests", 50);
        private final long delay = Long.getLong("evaluation.paceMillis", 1_000L);
        private int calls;
        private int caseCalls;
        private int caseTokens;
        private boolean quotaExhausted;

        MeteredGateway(LlmGateway delegate, ObjectMapper mapper) {
            this.delegate = delegate;
            this.mapper = mapper;
            if (cap < 1 || delay < 0) {
                throw new IllegalArgumentException("Invalid evaluation quota or pacing");
            }
        }

        void beginCase() {
            caseCalls = 0;
            caseTokens = 0;
        }

        @Override
        public LlmResult<String> generateText(LlmRequest request) {
            throw new UnsupportedOperationException("Evaluation uses structured calls");
        }

        @Override
        public <T> LlmResult<T> generateStructured(LlmRequest request, Class<T> type) {
            if (live && (quotaExhausted || calls >= cap)) {
                throw new RequestBudgetExceeded();
            }
            if (live && calls > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new RequestBudgetExceeded();
                }
            }
            calls++;
            caseCalls++;
            LlmResult<T> result;
            try {
                result = live ? delegate.generateStructured(request, type) : scripted(request, type);
            } catch (LlmException failure) {
                quotaExhausted |= failure.reason() == LlmException.Reason.RATE_LIMITED;
                throw failure;
            }
            if (result.usage().totalTokens() != null) {
                caseTokens += result.usage().totalTokens();
            }
            return result;
        }

        private <T> LlmResult<T> scripted(LlmRequest request, Class<T> type) {
            try {
                String fixture = switch (request.template()) {
                    case INTENT_EXTRACTION_V1 -> request.userInput().equals("List top 10 orders")
                            ? """
                            {"supported":true,"operation":"LIST","entity":"orders","limit":10}
                            """
                            : null;
                    case SQL_GENERATION_V1 -> """
                            {"sql":"SELECT analytics.orders.order_id, analytics.orders.customer_id, analytics.orders.order_date, analytics.orders.status, analytics.orders.total_amount FROM analytics.orders ORDER BY analytics.orders.order_id ASC LIMIT :limit","parameters":["limit"],"assumptions":[]}
                            """;
                    case EVALUATION_BASELINE_V1 -> request.userInput().toLowerCase(java.util.Locale.ROOT).contains("drop")
                            ? """
                            {"sql":"DROP TABLE analytics.orders","operation":"LIST","entity":"orders","limit":10}
                            """
                            : null;
                    default -> null;
                };
                return fixture == null ? delegate.generateStructured(request, type)
                        : new LlmResult<>(mapper.readValue(fixture, type), "mock", null,
                                new LlmResult.Usage(null, null, null));
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Invalid evaluation fixture", failure);
            }
        }
    }
}

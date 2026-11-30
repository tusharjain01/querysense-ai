package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate;
import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.FilterOperator;
import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.IntentTimeResolver;
import com.querysense.analytics.intent.QueryFilter;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.SortDirection;
import com.querysense.analytics.intent.TimeRange;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.common.web.ApiException;
import com.querysense.llm.LlmException;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import static com.querysense.analytics.clarification.ClarificationResolution.Issue.*;
import static com.querysense.analytics.clarification.ClarificationResolution.Status.*;

@Service
@Profile("!smoke")
public class ClarificationService {
    private final List<AmbiguityDetector> detectors;
    private final ClarificationPolicy policy;
    private final ClarificationOptions options;
    private final ClarificationAnswerResolver answers;
    private final IntentExtractionService intents;
    private final SchemaRegistryService registry;
    private final Validator validator;
    private final Clock clock;

    ClarificationService(List<AmbiguityDetector> detectors, ClarificationPolicy policy, ClarificationOptions options,
                         ClarificationAnswerResolver answers, IntentExtractionService intents,
                         SchemaRegistryService registry, Validator validator, Clock clock) {
        this.detectors = List.copyOf(detectors);
        this.policy = policy;
        this.options = options;
        this.answers = answers;
        this.intents = intents;
        this.registry = registry;
        this.validator = validator;
        this.clock = clock;
    }

    public ClarificationResolution start(String question, IntentAnalysis analysis) {
        if (analysis.status() == IntentAnalysis.Status.UNSUPPORTED) {
            return unsupported(0);
        }
        if (question == null || question.length() > 8_000) {
            throw new IllegalArgumentException("Invalid clarification question");
        }
        QueryIntent intent = analysis.intent();
        var detected = detect(intent, analysis.ambiguities(), question);
        for (var ambiguity : detected) {
            if (ambiguity.type() == AmbiguityType.CONTEXTUAL_REFERENCE) {
                intent = patch(intent, ambiguity.field(), null, null, null, null);
            }
        }
        var checked = intents.revalidate(intent, candidates(detected));
        return finish(checked, detected, 0);
    }

    public ClarificationResolution select(ClarificationResolution state, String optionId) {
        return answer(state, () -> answers.select(state.question(), optionId));
    }

    public ClarificationResolution reply(ClarificationResolution state, String text) {
        return answer(state, () -> answers.resolve(state.question(), text));
    }

    private ClarificationResolution answer(ClarificationResolution state, Supplier<ClarificationPatch> answer) {
        if (state.status() != QUESTION) {
            return state;
        }
        int rounds = state.rounds() + 1;
        Instant receivedAt = clock.instant();
        Field field = state.question().field();
        try {
            var change = answer.get();
            if (change == null || !validator.validate(change).isEmpty() || !matchesField(state.question(), change)) {
                return retry(state, rounds, INVALID_ANSWER);
            }
            var filter = change.filter() == null ? null : filter(change.filter());
            if (filter != null && state.intent().filters().stream()
                    .anyMatch(existing -> conflicts(existing, filter))) {
                return retry(state, rounds, CONFLICTING_ANSWER);
            }
            var period = period(field, change, receivedAt);
            var updated = patch(state.intent(), field, change.choice(), period, filter, change.limit());
            var pending = state.ambiguities().stream().filter(ambiguity -> ambiguity.field() != field).toList();
            var checked = intents.revalidate(updated, candidates(pending));
            if (checked.status() == IntentAnalysis.Status.UNSUPPORTED) {
                return retry(state, rounds, CONFLICTING_ANSWER);
            }
            if (checked.ambiguities().stream().anyMatch(ambiguity -> ambiguity.field() == field)) {
                return retry(state, rounds, INVALID_ANSWER);
            }
            var resolved = finish(checked, pending, rounds);
            return resolved.status() == UNSUPPORTED ? retry(state, rounds, CONFLICTING_ANSWER) : resolved;
        } catch (LlmException exception) {
            var issue = switch (exception.reason()) {
                case INVALID_RESPONSE, REJECTED -> INVALID_ANSWER;
                case RATE_LIMITED, TIMEOUT, UNAVAILABLE, MISCONFIGURED, CIRCUIT_OPEN, TRUNCATED_RESPONSE -> PROVIDER_UNAVAILABLE;
            };
            return retry(state, issue == PROVIDER_UNAVAILABLE ? state.rounds() : rounds, issue);
        } catch (ApiException | IllegalArgumentException exception) {
            return retry(state, rounds, INVALID_ANSWER);
        }
    }

    private static boolean conflicts(QueryFilter existing, QueryFilter answer) {
        if (!existing.column().equals(answer.column()) || sameFilter(existing, answer)) {
            return false;
        }
        boolean existingLower = lowerBound(existing);
        boolean answerLower = lowerBound(answer);
        if (existingLower == answerLower) {
            return true;
        }
        var lower = existingLower ? existing : answer;
        var upper = existingLower ? answer : existing;
        if (upper.operator() != FilterOperator.LT
                && upper.operator() != FilterOperator.LTE
                || lower.values().size() != 1 || upper.values().size() != 1
                || !(lower.values().getFirst() instanceof QueryFilter.Number start)
                || !(upper.values().getFirst() instanceof QueryFilter.Number end)) {
            return true;
        }
        int comparison = start.value().compareTo(end.value());
        return comparison > 0 || comparison == 0
                && (lower.operator() != FilterOperator.GTE
                || upper.operator() != FilterOperator.LTE);
    }

    private static boolean sameFilter(QueryFilter first, QueryFilter second) {
        return first.column().equals(second.column()) && first.operator() == second.operator()
                && containsValues(first, second) && containsValues(second, first);
    }

    private static boolean containsValues(QueryFilter first, QueryFilter second) {
        return second.values().stream().allMatch(value -> first.values().stream().anyMatch(existing -> {
            if (existing instanceof QueryFilter.Number left && value instanceof QueryFilter.Number right) {
                return left.value().compareTo(right.value()) == 0;
            }
            return existing.equals(value);
        }));
    }

    private static boolean lowerBound(QueryFilter filter) {
        return filter.operator() == FilterOperator.GT
                || filter.operator() == FilterOperator.GTE;
    }

    private ClarificationResolution finish(IntentAnalysis analysis, List<Ambiguity> carry, int rounds) {
        if (analysis.status() == IntentAnalysis.Status.UNSUPPORTED) {
            return unsupported(rounds);
        }
        var intent = analysis.intent();
        var preservedTypes = carry.stream().map(ambiguity ->
                new Ambiguity(ambiguity.type(), ambiguity.field(), List.of())).toList();
        var pending = merge(preservedTypes, detect(intent, analysis.ambiguities(), ""));
        var status = policy.decide(false, pending, rounds);
        if (status != COMPLETE) {
            return outcome(status, intent, pending, List.of(), rounds, null);
        }
        Integer defaultLimit = policy.defaultLimit(intent);
        if (defaultLimit == null) {
            return outcome(COMPLETE, intent, List.of(), List.of(), rounds, null);
        }
        var checked = intents.revalidate(patch(intent, Field.LIMIT, null, null, null, defaultLimit), List.of());
        if (checked.status() != IntentAnalysis.Status.CLEAR) {
            return unsupported(rounds);
        }
        var assumption = new ClarificationResolution.Assumption("limit", defaultLimit.toString(),
                "No result limit was specified. Listing and ranking use the configured safe row cap.");
        return outcome(COMPLETE, checked.intent(), List.of(), List.of(assumption), rounds, null);
    }

    private ClarificationResolution retry(ClarificationResolution state, int rounds, ClarificationResolution.Issue issue) {
        return outcome(policy.decide(false, state.ambiguities(), rounds), state.intent(),
                state.ambiguities(), state.assumptions(), rounds, issue);
    }

    private ClarificationResolution outcome(ClarificationResolution.Status status, QueryIntent intent,
                                            List<Ambiguity> pending, List<ClarificationResolution.Assumption> assumptions,
                                            int rounds, ClarificationResolution.Issue issue) {
        ClarificationQuestion question = null;
        if (status == QUESTION) {
            var proposed = options.question(intent, pending.getFirst());
            var otherFields = candidates(pending.subList(1, pending.size()));
            var now = clock.instant();
            var allowed = proposed.options().stream()
                    .filter(option -> validOption(intent, proposed.field(), option, otherFields, now)).toList();
            if (allowed.isEmpty() && switch (proposed.field()) {
                case OPERATION, ENTITY, METRIC, DIMENSION, SORT_DIRECTION -> true;
                default -> false;
            }) {
                return unsupported(rounds);
            }
            question = new ClarificationQuestion(proposed.field(), proposed.text(), allowed);
        }
        return new ClarificationResolution(status, intent, question, pending, assumptions, rounds, issue);
    }

    private boolean validOption(QueryIntent intent, Field field, ClarificationOption option,
                                List<AmbiguityCandidate> pending, Instant now) {
        try {
            String choice = ClarificationOptions.key(option);
            var selection = new ClarificationPatch(choice, null, null, null);
            var updated = patch(intent, field, choice, period(field, selection, now), null, null);
            var checked = intents.revalidate(updated, pending);
            return checked.status() != IntentAnalysis.Status.UNSUPPORTED
                    && checked.ambiguities().stream().noneMatch(ambiguity -> ambiguity.field() == field);
        } catch (ApiException | IllegalArgumentException exception) {
            return false;
        }
    }

    private ClarificationResolution unsupported(int rounds) {
        return outcome(policy.decide(true, List.of(), rounds), null, List.of(), List.of(), rounds, UNSUPPORTED_INTENT);
    }

    private List<Ambiguity> detect(QueryIntent intent, List<AmbiguityCandidate> candidates, String question) {
        var context = new AmbiguityDetector.Context(intent, candidates, question);
        return merge(List.of(), detectors.stream().flatMap(detector -> detector.detect(context).stream()).toList());
    }

    private List<Ambiguity> merge(List<Ambiguity> first, List<Ambiguity> second) {
        var grouped = new EnumMap<Field, Ambiguity>(Field.class);
        java.util.stream.Stream.concat(first.stream(), second.stream()).forEach(ambiguity ->
                grouped.merge(ambiguity.field(), ambiguity, (left, right) -> {
                    var preferred = left.type().compareTo(right.type()) <= 0 ? left : right;
                    var values = new TreeSet<>(left.candidates());
                    values.addAll(right.candidates());
                    return new Ambiguity(preferred.type(), preferred.field(), List.copyOf(values));
                }));
        return grouped.values().stream().sorted(policy.priority()).toList();
    }

    private static List<AmbiguityCandidate> candidates(List<Ambiguity> ambiguities) {
        return ambiguities.stream().map(ambiguity -> new AmbiguityCandidate(ambiguity.field(), ambiguity.candidates())).toList();
    }

    private static boolean matchesField(ClarificationQuestion question, ClarificationPatch patch) {
        int provided = (patch.choice() == null ? 0 : 1) + (patch.period() == null ? 0 : 1)
                + (patch.filter() == null ? 0 : 1) + (patch.limit() == null ? 0 : 1);
        if (provided != 1) {
            return false;
        }
        if (patch.choice() != null) {
            return question.options().stream().anyMatch(option -> ClarificationOptions.key(option).equals(patch.choice()));
        }
        return switch (question.field()) {
            case TIME_RANGE, COMPARISON_TIME_RANGE -> patch.period() != null
                    && List.of("ABSOLUTE", "LAST_N_DAYS").contains(patch.period().kind());
            case FILTER -> patch.filter() != null;
            case LIMIT -> patch.limit() != null;
            default -> false;
        };
    }

    private TimeRange period(Field field, ClarificationPatch patch, Instant receivedAt) {
        if (field != Field.TIME_RANGE && field != Field.COMPARISON_TIME_RANGE) {
            return null;
        }
        if (patch.period() == null) {
            return IntentTimeResolver.resolve(patch.choice(), null, null, null, registry.businessTimezone(), receivedAt,
                    registry.fiscalYearStartMonth());
        }
        var value = patch.period();
        return IntentTimeResolver.resolve(value.kind(), value.startDate(), value.endDateExclusive(),
                value.days(), registry.businessTimezone(), receivedAt,
                    registry.fiscalYearStartMonth());
    }

    private static QueryFilter filter(ClarificationPatch.Filter filter) {
        if (filter.operator() != FilterOperator.IN && filter.values().size() != 1) {
            throw new IllegalArgumentException("A scalar filter requires one value");
        }
        var ids = filter.column().split("\\.", -1);
        if (ids.length != 2) {
            throw new IllegalArgumentException("Invalid filter field");
        }
        List<QueryFilter.Value> values = filter.values().stream().<QueryFilter.Value>map(value -> {
            if (value.isTextual()) {
                return new QueryFilter.Text(value.textValue());
            }
            if (value.isNumber() && (!value.isFloatingPointNumber() || Double.isFinite(value.doubleValue()))) {
                return new QueryFilter.Number(value.decimalValue());
            }
            throw new IllegalArgumentException("Invalid filter value");
        }).toList();
        return new QueryFilter(new ColumnRef(ids[0], ids[1]), filter.operator(), values);
    }

    private static QueryIntent patch(QueryIntent intent, Field field, String choice, TimeRange period,
                                     QueryFilter filter, Integer limit) {
        var dimensions = new ArrayList<>(intent.dimensions());
        var filters = new ArrayList<>(intent.filters());
        if (field == Field.DIMENSION && choice != null) {
            dimensions.add(choice);
        }
        if (field == Field.FILTER && filter != null && filters.stream().noneMatch(existing -> sameFilter(existing, filter))) {
            filters.add(filter);
        }
        return new QueryIntent(
                field == Field.OPERATION ? choice == null ? null : QueryOperation.valueOf(choice) : intent.operation(),
                field == Field.ENTITY ? choice : intent.entity(),
                field == Field.METRIC ? choice : intent.metric(),
                dimensions, filters,
                field == Field.TIME_RANGE ? period : intent.timeRange(),
                field == Field.COMPARISON_TIME_RANGE ? period : intent.comparisonTimeRange(),
                field == Field.SORT_DIRECTION ? SortDirection.valueOf(choice) : intent.sortDirection(),
                field == Field.LIMIT ? limit : intent.limit());
    }
}

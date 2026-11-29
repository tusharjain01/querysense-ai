package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.RecentOrderRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import static com.querysense.analytics.clarification.AmbiguityType.*;
import static com.querysense.analytics.intent.AmbiguityCandidate.Field.*;

@Configuration(proxyBeanMethods = false)
@Profile("!smoke")
class AmbiguityDetectors {
    private static final List<String> TIME_DIMENSIONS = List.of("DAY", "WEEK", "MONTH");
    private static final Pattern VAGUE_TIME = Pattern.compile("\\b(recent|recently|lately)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern VAGUE_FILTER = Pattern.compile(
            "\\b(certain|selected|specific) (customers|cities|products|categories|orders)\\b",
            Pattern.CASE_INSENSITIVE);

    @Bean
    AmbiguityDetector metricDetector() {
        return context -> missing(context.intent().operation() != null
                && context.intent().operation() != QueryOperation.LIST && context.intent().metric() == null,
                AmbiguityType.METRIC, Field.METRIC);
    }

    @Bean
    AmbiguityDetector entityDetector() {
        return context -> missing(context.intent().operation() == QueryOperation.LIST && context.intent().entity() == null,
                AmbiguityType.ENTITY, Field.ENTITY);
    }

    @Bean
    AmbiguityDetector temporalDetector() {
        return context -> {
            var result = new ArrayList<Ambiguity>();
            if (context.intent().timeRange() == null && (context.flagged(TIME_RANGE)
                    || VAGUE_TIME.matcher(context.question()).find()
                    && !(context.intent().recentOrderList() && RecentOrderRequest.limit(context.question()).isPresent()))) {
                result.add(new Ambiguity(TEMPORAL, TIME_RANGE, List.of()));
            }
            if (context.intent().operation() == QueryOperation.TREND
                    && context.intent().dimensions().stream().noneMatch(TIME_DIMENSIONS::contains)) {
                result.add(new Ambiguity(TEMPORAL, DIMENSION, TIME_DIMENSIONS));
            }
            return result;
        };
    }

    @Bean
    AmbiguityDetector filterDetector() {
        return context -> missing(context.flagged(Field.FILTER) || context.intent().filters().isEmpty()
                && VAGUE_FILTER.matcher(context.question()).find(), AmbiguityType.FILTER, Field.FILTER);
    }

    @Bean
    AmbiguityDetector comparisonDetector() {
        return context -> {
            if (context.intent().operation() != QueryOperation.COMPARISON
                    || !context.intent().dimensions().isEmpty() && context.intent().comparisonTimeRange() == null
                    && !context.flagged(COMPARISON_TIME_RANGE)) {
                return List.of();
            }
            var result = new ArrayList<Ambiguity>();
            if (context.intent().timeRange() == null) {
                result.add(new Ambiguity(COMPARISON, TIME_RANGE, List.of()));
            }
            if (context.intent().comparisonTimeRange() == null) {
                result.add(new Ambiguity(COMPARISON, COMPARISON_TIME_RANGE, List.of()));
            }
            return result;
        };
    }

    @Bean
    AmbiguityDetector aggregationDetector() {
        return context -> {
            var intent = context.intent();
            var result = new ArrayList<Ambiguity>();
            if (intent.operation() == null) {
                result.add(new Ambiguity(AGGREGATION, OPERATION, List.of()));
            }
            if ((intent.operation() == QueryOperation.RANKING || intent.operation() == QueryOperation.DISTRIBUTION)
                    && intent.dimensions().isEmpty()) {
                result.add(new Ambiguity(AGGREGATION, DIMENSION, List.of()));
            }
            if (intent.operation() == QueryOperation.RANKING && intent.sortDirection() == null) {
                result.add(new Ambiguity(AGGREGATION, SORT_DIRECTION, List.of("ASC", "DESC")));
            }
            return result;
        };
    }

    @Bean
    AmbiguityDetector semanticDetector() {
        return context -> context.candidates().stream()
                .map(candidate -> new Ambiguity(SEMANTIC, candidate.field(), candidate.candidates())).toList();
    }

    @Bean
    AmbiguityDetector contextualReferenceDetector() {
        return context -> {
            String question = context.question().toLowerCase(Locale.ROOT);
            var result = new ArrayList<Ambiguity>();
            reference(question, "\\bsame (metric|measure)\\b", Field.METRIC, result);
            reference(question, "\\b(same (period|dates|time range)|that period)\\b", TIME_RANGE, result);
            reference(question, "\\bsame filters?\\b", Field.FILTER, result);
            reference(question, "\\b(same (entity|table)|that (entity|table))\\b", Field.ENTITY, result);
            reference(question, "\\bsame (as before|report)\\b", OPERATION, result);
            return result;
        };
    }

    private static void reference(String question, String regex, Field field, List<Ambiguity> result) {
        if (Pattern.compile(regex).matcher(question).find()) {
            result.add(new Ambiguity(CONTEXTUAL_REFERENCE, field, List.of()));
        }
    }

    private static List<Ambiguity> missing(boolean missing, AmbiguityType type, Field field) {
        return missing ? List.of(new Ambiguity(type, field, List.of())) : List.of();
    }
}

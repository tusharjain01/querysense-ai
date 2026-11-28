package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!smoke")
class ClarificationPolicy {
    private final int maxRounds;
    private final int defaultLimit;

    ClarificationPolicy(@Value("${querysense.clarification.max-rounds}") int maxRounds,
                        @Value("${querysense.intent.max-results}") int maxResults) {
        if (maxRounds < 1 || maxRounds > 4 || maxResults < 1) {
            throw new IllegalArgumentException("Clarification rounds must be in [1, 4] and result limits positive");
        }
        this.maxRounds = maxRounds;
        defaultLimit = Math.min(50, maxResults);
    }

    ClarificationResolution.Status decide(boolean unsupported, List<Ambiguity> pending, int rounds) {
        if (unsupported) {
            return ClarificationResolution.Status.UNSUPPORTED;
        }
        if (pending.isEmpty()) {
            return ClarificationResolution.Status.COMPLETE;
        }
        return rounds < maxRounds ? ClarificationResolution.Status.QUESTION : ClarificationResolution.Status.EXHAUSTED;
    }

    Integer defaultLimit(QueryIntent intent) {
        return intent.limit() == null
                && (intent.operation() == QueryOperation.LIST || intent.operation() == QueryOperation.RANKING)
                ? defaultLimit : null;
    }

    Comparator<Ambiguity> priority() {
        return Comparator.comparingInt((Ambiguity ambiguity) -> switch (ambiguity.field()) {
            case OPERATION -> 0;
            case ENTITY -> 1;
            case METRIC -> 2;
            case TIME_RANGE -> 3;
            case COMPARISON_TIME_RANGE -> 4;
            case DIMENSION -> 5;
            case FILTER -> 6;
            case SORT_DIRECTION -> 7;
            case LIMIT -> 8;
        }).thenComparing(Ambiguity::type);
    }
}

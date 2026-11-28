package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.QueryIntent;
import java.util.List;

/** Immutable result and continuation state for the caller. */
public record ClarificationResolution(Status status, QueryIntent intent, ClarificationQuestion question,
                                      List<Ambiguity> ambiguities, List<Assumption> assumptions, int rounds,
                                      Issue issue) {
    public ClarificationResolution {
        ambiguities = List.copyOf(ambiguities);
        assumptions = List.copyOf(assumptions);
    }

    public QueryIntent requireCompleteIntent() {
        if (status != Status.COMPLETE || intent == null || !ambiguities.isEmpty()) {
            throw new IllegalStateException("Clarification is incomplete");
        }
        return intent;
    }

    public enum Status { COMPLETE, QUESTION, UNSUPPORTED, EXHAUSTED }
    public enum Issue { INVALID_ANSWER, CONFLICTING_ANSWER, PROVIDER_UNAVAILABLE, UNSUPPORTED_INTENT }
    public record Assumption(String field, String value, String explanation) {}
}

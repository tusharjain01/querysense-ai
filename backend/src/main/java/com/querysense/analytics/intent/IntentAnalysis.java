package com.querysense.analytics.intent;

import java.util.List;

public record IntentAnalysis(Status status, QueryIntent intent, List<AmbiguityCandidate> ambiguities,
                             UnsupportedReason unsupportedReason) {
    public IntentAnalysis {
        ambiguities = List.copyOf(ambiguities);
    }

    public enum Status { CLEAR, AMBIGUOUS, UNSUPPORTED }
    public enum UnsupportedReason { OUT_OF_SCOPE, UNKNOWN_ENTITY, UNKNOWN_METRIC, UNKNOWN_DIMENSION,
        UNSUPPORTED_FILTER, INCOMPATIBLE_SELECTION, UNSUPPORTED_TIME_RANGE }
}

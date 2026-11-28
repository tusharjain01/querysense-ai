package com.querysense.analytics.intent;

import java.util.List;

public record AmbiguityCandidate(Field field, List<String> candidates) {
    public AmbiguityCandidate {
        candidates = List.copyOf(candidates);
    }

    public enum Field {
        OPERATION, ENTITY, METRIC, DIMENSION, FILTER, TIME_RANGE, COMPARISON_TIME_RANGE, SORT_DIRECTION, LIMIT
    }
}

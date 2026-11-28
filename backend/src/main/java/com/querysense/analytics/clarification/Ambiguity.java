package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import java.util.List;

public record Ambiguity(AmbiguityType type, Field field, List<String> candidates) {
    public Ambiguity {
        candidates = List.copyOf(candidates);
    }
}

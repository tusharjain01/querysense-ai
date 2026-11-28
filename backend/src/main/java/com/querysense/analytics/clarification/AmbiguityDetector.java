package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate;
import com.querysense.analytics.intent.QueryIntent;
import java.util.List;

public interface AmbiguityDetector {
    List<Ambiguity> detect(Context context);

    record Context(QueryIntent intent, List<AmbiguityCandidate> candidates, String question) {
        public boolean flagged(AmbiguityCandidate.Field field) {
            return candidates.stream().anyMatch(candidate -> candidate.field() == field);
        }

        @Override
        public String toString() {
            return "Context[question redacted]";
        }
    }
}

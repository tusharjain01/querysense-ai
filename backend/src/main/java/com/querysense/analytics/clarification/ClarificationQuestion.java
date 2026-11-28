package com.querysense.analytics.clarification;

import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import java.util.List;

public record ClarificationQuestion(Field field, String text, List<ClarificationOption> options) {
    public ClarificationQuestion {
        options = List.copyOf(options);
    }
}

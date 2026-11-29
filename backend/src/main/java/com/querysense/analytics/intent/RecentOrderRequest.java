package com.querysense.analytics.intent;

import java.util.OptionalInt;
import java.util.regex.Pattern;

/** Recognizes a bounded latest-orders request without inferring a time window. */
public final class RecentOrderRequest {
    private static final Pattern WORDING = Pattern.compile(
            "(?:list|show|get) (?:me )?(?:the )?([0-9]{1,4}) (?:most recent|latest) orders[.!?]?",
            Pattern.CASE_INSENSITIVE);

    private RecentOrderRequest() {}

    public static OptionalInt limit(String question) {
        var match = WORDING.matcher(question.strip());
        return match.matches() ? OptionalInt.of(Integer.parseInt(match.group(1))) : OptionalInt.empty();
    }
}

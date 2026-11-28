package com.querysense.analytics.intent;

import java.time.Instant;

public record TimeRange(Instant startInclusive, Instant endExclusive) {
    public TimeRange {
        if (!startInclusive.isBefore(endExclusive)) {
            throw new IllegalArgumentException("Time range must have a positive duration");
        }
    }
}

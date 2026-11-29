package com.querysense.retention;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "querysense.retention")
public record RetentionProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("P90D") Duration historyMaxAge,
        @DefaultValue("P30D") Duration resultSnapshotMaxAge,
        @DefaultValue("P180D") Duration auditMaxAge,
        @DefaultValue("PT1H") Duration cleanupInterval
) {
    public RetentionProperties {
        if (historyMaxAge == null || historyMaxAge.isNegative() || historyMaxAge.isZero()) {
            throw new IllegalArgumentException("historyMaxAge must be positive");
        }
        if (resultSnapshotMaxAge == null || resultSnapshotMaxAge.isNegative() || resultSnapshotMaxAge.isZero()) {
            throw new IllegalArgumentException("resultSnapshotMaxAge must be positive");
        }
        if (auditMaxAge == null || auditMaxAge.isNegative() || auditMaxAge.isZero()) {
            throw new IllegalArgumentException("auditMaxAge must be positive");
        }
        if (cleanupInterval == null || cleanupInterval.isNegative() || cleanupInterval.isZero()) {
            throw new IllegalArgumentException("cleanupInterval must be positive");
        }
    }
}

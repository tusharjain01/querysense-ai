package com.querysense.conversation;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "querysense.conversation")
record ConversationSettings(
        Duration cacheTtl,
        @Min(100) @Max(16_000) int maxMessageLength,
        @Min(1) @Max(100) int pageSizeDefault,
        @Min(1) @Max(1000) int pageSizeMax,
        Duration leaseDuration) {

    ConversationSettings {
        if (cacheTtl == null) cacheTtl = Duration.ofMinutes(30);
        if (maxMessageLength == 0) maxMessageLength = 8_000;
        if (pageSizeDefault == 0) pageSizeDefault = 20;
        if (pageSizeMax == 0) pageSizeMax = 100;
        if (leaseDuration == null) leaseDuration = Duration.ofMinutes(2);
    }
}

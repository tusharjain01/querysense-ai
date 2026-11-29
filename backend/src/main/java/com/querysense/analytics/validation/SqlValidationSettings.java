package com.querysense.analytics.validation;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "querysense.validation")
record SqlValidationSettings(
        @Min(1) @Max(10) int maxJoins,
        @Min(1) @Max(50) int maxSelectItems,
        @Min(1) @Max(50) int maxWherePredicates,
        @Min(4) @Max(40) int maxExpressionDepth,
        @Min(1) @Max(50) int maxParameters) {

    SqlValidationSettings {
        if (maxJoins == 0) maxJoins = 4;
        if (maxSelectItems == 0) maxSelectItems = 25;
        if (maxWherePredicates == 0) maxWherePredicates = 25;
        if (maxExpressionDepth == 0) maxExpressionDepth = 20;
        if (maxParameters == 0) maxParameters = 30;
    }
}

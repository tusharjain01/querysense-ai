package com.querysense.analytics.intent;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Untrusted structured provider output. Only the validator can turn it into an intent. */
record IntentProposal(@NotNull Boolean supported, QueryOperation operation, @Size(max = 64) String entity,
                      @Size(max = 64) String metric, @Size(max = 8) List<@NotNull @Size(max = 64) String> dimensions,
                      @Size(max = 12) List<@NotNull @Valid Filter> filters, @Valid Period timeRange,
                      @Valid Period comparisonTimeRange, SortDirection sortDirection, Integer limit,
                      @Size(max = 9) List<@NotNull @Valid Ambiguity> ambiguities) {
    record Filter(@NotNull @Size(max = 128) String column, @NotNull FilterOperator operator,
                  @NotNull @Size(min = 1, max = 20) List<@NotNull JsonNode> values) {}

    record Period(PeriodKind kind, @Size(max = 10) String startDate, @Size(max = 10) String endDateExclusive,
                  Integer days) {}

    enum PeriodKind {
        ABSOLUTE, TODAY, YESTERDAY, THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH,
        THIS_QUARTER, LAST_QUARTER, THIS_FISCAL_QUARTER, LAST_FISCAL_QUARTER, THIS_YEAR, LAST_YEAR, LAST_N_DAYS
    }

    record Ambiguity(@NotNull AmbiguityCandidate.Field field,
                     @Size(max = 8) List<@NotNull @Size(max = 64) String> candidates) {}
}

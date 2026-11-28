package com.querysense.analytics.clarification;

import com.fasterxml.jackson.databind.JsonNode;
import com.querysense.analytics.intent.FilterOperator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

record ClarificationPatch(@Size(max = 64) String choice, @Valid Period period, @Valid Filter filter, Integer limit) {
    record Period(@NotNull @Size(max = 32) String kind, @Size(max = 10) String startDate,
                  @Size(max = 10) String endDateExclusive, Integer days) {}

    record Filter(@NotNull @Size(max = 128) String column, @NotNull FilterOperator operator,
                  @NotNull @Size(min = 1, max = 20) List<@NotNull JsonNode> values) {}
}

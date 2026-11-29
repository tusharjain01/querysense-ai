package com.querysense.analytics.generation;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

record SqlProposal(
        @NotBlank @Size(max = 8_000) String sql,
        @NotNull @Size(max = 50) List<@NotBlank @Size(max = 64) String> parameters,
        @NotNull @Size(max = 20) List<@NotBlank @Size(max = 300) String> assumptions) {

    SqlProposal {
        parameters = parameters == null ? null : List.copyOf(parameters);
        assumptions = assumptions == null ? null : List.copyOf(assumptions);
    }
}

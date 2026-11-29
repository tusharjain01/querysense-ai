package com.querysense.llm;

import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "RUN_GEMINI_LIVE_TEST", matches = "true")
@ActiveProfiles({"test", "smoke"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "querysense.llm.provider=gemini",
        "querysense.llm.fallback=none",
        "querysense.llm.max-attempts=1"
})
class GeminiLiveIT {
    record Check(@NotBlank String status) {}

    @Test
    void generatesStructuredResponseThroughConfiguredGeminiModel(@Autowired LlmGateway gateway) {
        var response = gateway.generateStructured(
                new LlmRequest(LlmRequest.Template.PROVIDER_CHECK_V1, "Synthetic connectivity check."), Check.class);
        assertThat(response.provider()).isEqualTo("gemini");
        assertThat(response.value().status()).isEqualTo("OK");
    }
}

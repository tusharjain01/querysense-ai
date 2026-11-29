package com.querysense.llm;

import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "RUN_OPENROUTER_LIVE_TEST", matches = "true")
@ActiveProfiles({"test", "smoke"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "querysense.llm.provider=gemini",
        "querysense.llm.fallback=openrouter",
        "querysense.llm.max-attempts=1"
})
class OpenRouterLiveIT {
    record Check(@NotBlank String status) {}

    @MockitoBean(name = "geminiLlmProvider")
    private LlmProvider primary;

    @Test
    void usesConfiguredLiveFallbackWhenGeminiIsRateLimited(@Autowired LlmGateway gateway) {
        when(primary.name()).thenReturn("gemini");
        when(primary.complete(eq(LlmRequest.Template.PROVIDER_CHECK_V1), any(), any(), eq(true)))
                .thenThrow(new LlmException(LlmException.Reason.RATE_LIMITED));

        var response = gateway.generateStructured(
                new LlmRequest(LlmRequest.Template.PROVIDER_CHECK_V1, "Synthetic connectivity check."), Check.class);

        assertThat(response.provider()).isEqualTo("openrouter");
        assertThat(response.value().status()).isEqualTo("OK");
    }
}

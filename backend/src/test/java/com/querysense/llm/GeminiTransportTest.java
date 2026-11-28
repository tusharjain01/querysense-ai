package com.querysense.llm;

import com.google.genai.Client;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class GeminiTransportTest {
    @Test
    void usesOneHttpAttemptAndMapsActualSdkErrorsAndTimeouts() throws Exception {
        var requests = new AtomicInteger();
        var replyStatus = new AtomicInteger(503);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                if (replyStatus.get() == 0) {
                    // Leave the request pending beyond the configured call timeout.
                    try {
                        Thread.sleep(Duration.ofSeconds(2));
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                    return;
                }
                byte[] body = """
                        {"error":{"code":503,"message":"synthetic private provider detail","status":"UNAVAILABLE"}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(503, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        var settings = new LlmSettings(LlmSettings.Provider.GEMINI, Duration.ofMillis(600),
                Duration.ofSeconds(2), 1, Duration.ZERO,
                4, Duration.ofSeconds(30), 100, 128);
        var http = LlmConfiguration.transportOptions(settings).toBuilder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
        try (var client = Client.builder().apiKey("synthetic-test-key").vertexAI(false).httpOptions(http).build()) {
            var environment = new MockEnvironment()
                    .withProperty("spring.ai.google.genai.chat.options.model", "configured-test-model");
            var provider = new LlmConfiguration().geminiLlmProvider(client, environment, settings);
            assertProviderFailure(provider, LlmException.Reason.UNAVAILABLE);
            assertThat(requests.get()).isEqualTo(1);
            replyStatus.set(0);
            assertProviderFailure(provider, LlmException.Reason.TIMEOUT);
            assertThat(requests.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    private static void assertProviderFailure(LlmProvider provider, LlmException.Reason reason) {
        assertThatExceptionOfType(LlmException.class)
                .isThrownBy(() -> provider.complete(LlmRequest.Template.PROVIDER_CHECK_V1,
                        "Synthetic instruction.", "Synthetic input.", false))
                .satisfies(error -> {
                    assertThat(error.reason()).isEqualTo(reason);
                    assertThat(error.getCause()).isNull();
                    assertThat(error.getMessage()).doesNotContain("private provider detail", "synthetic-test-key");
                });
    }
}

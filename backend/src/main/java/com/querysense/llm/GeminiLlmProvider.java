package com.querysense.llm;

import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import java.io.InterruptedIOException;
import java.util.stream.Collectors;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.retry.TransientAiException;

import static com.querysense.llm.LlmException.Reason.*;

final class GeminiLlmProvider implements LlmProvider {
    private final ChatModel chat;
    private final String model;
    private final int maxOutputTokens;

    GeminiLlmProvider(ChatModel chat, String model, int maxOutputTokens) {
        this.chat = chat;
        this.model = model;
        this.maxOutputTokens = maxOutputTokens;
    }

    @Override
    public String name() {
        return "gemini";
    }

    @Override
    public LlmResult<String> complete(LlmRequest.Template template, String instructions,
                                      String userInput, boolean structured) {
        var options = GoogleGenAiChatOptions.builder().model(model).candidateCount(1)
                .maxOutputTokens(maxOutputTokens).internalToolExecutionEnabled(false).includeThoughts(false)
                .includeExtendedUsageMetadata(true);
        if (structured) {
            options.responseMimeType("application/json");
        }
        try {
            var response = chat.call(new Prompt(
                    java.util.List.of(new SystemMessage(instructions), new UserMessage(userInput)), options.build()));
            return new LlmResult<>(completedText(response), name(), model, usage(response));
        } catch (LlmException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new LlmException(classify(exception));
        }
    }

    private static String completedText(ChatResponse response) {
        for (var generation : response.getResults()) {
            String finish = generation.getMetadata().getFinishReason();
            if ("MAX_TOKENS".equals(finish)) {
                throw new LlmException(TRUNCATED_RESPONSE);
            }
            if ((finish != null && !finish.equals("STOP")) || generation.getOutput().hasToolCalls()) {
                return null;
            }
        }
        return response.getResults().stream()
                .map(generation -> generation.getOutput().getText())
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.joining());
    }

    private static LlmResult.Usage usage(ChatResponse response) {
        var usage = response.getMetadata().getUsage();
        if (usage != null && usage.getNativeUsage() instanceof GenerateContentResponseUsageMetadata nativeUsage) {
            return new LlmResult.Usage(nativeUsage.promptTokenCount().orElse(null),
                    nativeUsage.candidatesTokenCount().orElse(null), nativeUsage.totalTokenCount().orElse(null));
        }
        return LlmResult.Usage.UNKNOWN;
    }

    private static LlmException.Reason classify(RuntimeException exception) {
        boolean transportFailure = false;
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiException failure) {
                return switch (failure.code()) {
                    case 401, 403, 404 -> MISCONFIGURED;
                    case 408, 504 -> TIMEOUT;
                    case 429 -> RATE_LIMITED;
                    case 500, 502, 503 -> UNAVAILABLE;
                    default -> REJECTED;
                };
            }
            if (cause instanceof InterruptedIOException) {
                return TIMEOUT;
            }
            transportFailure |= cause instanceof GenAiIOException || cause instanceof TransientAiException;
        }
        return transportFailure ? UNAVAILABLE : INVALID_RESPONSE;
    }
}

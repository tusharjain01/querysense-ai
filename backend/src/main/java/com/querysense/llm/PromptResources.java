package com.querysense.llm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import org.springframework.core.io.ClassPathResource;

final class PromptResources {
    private final EnumMap<LlmRequest.Template, String> instructions = new EnumMap<>(LlmRequest.Template.class);

    PromptResources() {
        for (var template : LlmRequest.Template.values()) {
            instructions.put(template, load(template, ".txt"));
        }
    }

    String instructions(LlmRequest.Template template) {
        return instructions.get(template);
    }

    static String load(LlmRequest.Template template, String suffix) {
        var resource = new ClassPathResource("prompts/" + template.resourceName() + suffix);
        try {
            String content = resource.getContentAsString(StandardCharsets.UTF_8).strip();
            if (content.isEmpty()) {
                throw new IllegalStateException("Empty LLM resource for " + template);
            }
            return content;
        } catch (IOException exception) {
            throw new IllegalStateException("Missing LLM resource for " + template, exception);
        }
    }
}

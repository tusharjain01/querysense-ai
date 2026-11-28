package com.querysense.llm;

import java.util.EnumMap;

final class MockLlmProvider implements LlmProvider {
    private record Fixture(String text, String json) {}

    private final EnumMap<LlmRequest.Template, Fixture> fixtures = new EnumMap<>(LlmRequest.Template.class);

    MockLlmProvider() {
        for (var template : LlmRequest.Template.values()) {
            fixtures.put(template, new Fixture(PromptResources.load(template, ".mock.txt"),
                    PromptResources.load(template, ".mock.json")));
        }
    }

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public LlmResult<String> complete(LlmRequest.Template template, String instructions,
                                      String userInput, boolean structured) {
        Fixture fixture = fixtures.get(template);
        return new LlmResult<>(structured ? fixture.json() : fixture.text(), name(), null, LlmResult.Usage.UNKNOWN);
    }
}

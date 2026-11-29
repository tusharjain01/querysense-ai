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
        if (structured && template == LlmRequest.Template.SQL_GENERATION_V1) {
            String entitySql = mockListSql(userInput);
            if (entitySql != null) {
                return new LlmResult<>(entitySql, name(), null, LlmResult.Usage.UNKNOWN);
            }
        }
        Fixture fixture = fixtures.get(template);
        return new LlmResult<>(structured ? fixture.json() : fixture.text(), name(), null, LlmResult.Usage.UNKNOWN);
    }

    private static String mockListSql(String userInput) {
        if (userInput == null || !userInput.startsWith("operation=LIST")) {
            return null;
        }
        String sql = null;
        if (userInput.contains("entity=categories")) {
            sql = "SELECT analytics.categories.category_id, analytics.categories.name FROM analytics.categories ORDER BY analytics.categories.category_id ASC LIMIT :limit";
        } else if (userInput.contains("entity=customers")) {
            sql = "SELECT analytics.customers.customer_id, analytics.customers.name, analytics.customers.city, analytics.customers.state FROM analytics.customers ORDER BY analytics.customers.customer_id ASC LIMIT :limit";
        } else if (userInput.contains("entity=products")) {
            sql = "SELECT analytics.products.product_id, analytics.products.category_id, analytics.products.name, analytics.products.price FROM analytics.products ORDER BY analytics.products.product_id ASC LIMIT :limit";
        } else if (userInput.contains("entity=order_items")) {
            sql = "SELECT analytics.order_items.item_id, analytics.order_items.order_id, analytics.order_items.product_id, analytics.order_items.quantity, analytics.order_items.unit_price, analytics.order_items.unit_cost FROM analytics.order_items ORDER BY analytics.order_items.item_id ASC LIMIT :limit";
        }
        if (sql == null) {
            return null;
        }
        return "{\"sql\":\"" + sql + "\",\"parameters\":[\"limit\"],\"assumptions\":[\"Ordered deterministically by primary key\"]}";
    }
}

package com.querysense.analytics.intent;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

public record QueryFilter(ColumnRef column, FilterOperator operator, List<Value> values) {
    public QueryFilter {
        values = List.copyOf(values);
    }

    @JsonDeserialize(using = ValueDeserializer.class)
    public sealed interface Value permits Text, Number {}
    public record Text(String value) implements Value {}
    public record Number(BigDecimal value) implements Value {}

    static final class ValueDeserializer extends JsonDeserializer<Value> {
        @Override
        public Value deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            JsonNode node = parser.getCodec().readTree(parser);
            JsonNode valueNode = node.get("value");
            if (valueNode == null || valueNode.isNull()) {
                return null;
            }
            if (valueNode.isNumber()) {
                return new Number(valueNode.decimalValue());
            }
            if (valueNode.isTextual()) {
                return new Text(valueNode.textValue());
            }
            throw context.weirdStringException(valueNode.toString(), Value.class, "Expected text or number filter value");
        }
    }
}

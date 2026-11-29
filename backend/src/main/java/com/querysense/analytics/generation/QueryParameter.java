package com.querysense.analytics.generation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Typed named SQL parameter bound strictly from validated application intent.
 */
public record QueryParameter(String name, ParameterType type, Object value) {

    public QueryParameter {
        Objects.requireNonNull(name, "Parameter name is required");
        Objects.requireNonNull(type, "Parameter type is required");
        Objects.requireNonNull(value, "Parameter value is required");
        if (value instanceof List<?> list) {
            value = List.copyOf(list);
        }
    }

    public static QueryParameter text(String name, String value) {
        return new QueryParameter(name, ParameterType.TEXT, value);
    }

    public static QueryParameter number(String name, BigDecimal value) {
        return new QueryParameter(name, ParameterType.NUMBER, value);
    }

    public static QueryParameter integer(String name, int value) {
        return new QueryParameter(name, ParameterType.INTEGER, value);
    }

    public static QueryParameter timestamp(String name, Instant value) {
        return new QueryParameter(name, ParameterType.TIMESTAMP, value);
    }

    public static QueryParameter textList(String name, List<String> values) {
        return new QueryParameter(name, ParameterType.TEXT_LIST, values);
    }

    public static QueryParameter numberList(String name, List<BigDecimal> values) {
        return new QueryParameter(name, ParameterType.NUMBER_LIST, values);
    }

    @Override
    public String toString() {
        return "QueryParameter[name=" + name + ", type=" + type + ", value=redacted]";
    }

    public enum ParameterType {
        TEXT, NUMBER, INTEGER, TIMESTAMP, TEXT_LIST, NUMBER_LIST
    }
}

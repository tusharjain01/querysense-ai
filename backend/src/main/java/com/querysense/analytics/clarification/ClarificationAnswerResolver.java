package com.querysense.analytics.clarification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.intent.AmbiguityCandidate.Field;
import com.querysense.analytics.intent.FilterOperator;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!smoke")
final class ClarificationAnswerResolver {
    private static final Pattern DATES = Pattern.compile("(\\d{4}-\\d{2}-\\d{2}) to (\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern TRAILING_DAYS = Pattern.compile("(?:last|past) ([0-9]{1,3}) days");
    private static final Pattern INTEGER = Pattern.compile("[+-]?[0-9]+");
    private static final Pattern FILTER = Pattern.compile(
            "([a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*) (EQ|NE|IN|LT|LTE|GT|GTE) (.+)");
    private static final int MAX_ANSWER_CHARS = 500;
    private final LlmGateway gateway;
    private final SchemaRegistryService registry;
    private final ObjectMapper json;

    ClarificationAnswerResolver(LlmGateway gateway, SchemaRegistryService registry, ObjectMapper json) {
        this.gateway = gateway;
        this.registry = registry;
        this.json = json;
    }

    ClarificationPatch select(ClarificationQuestion question, String id) {
        return question.options().stream().filter(option -> option.id().equals(id)).findFirst()
                .map(option -> choice(ClarificationOptions.key(option))).orElse(null);
    }

    ClarificationPatch resolve(ClarificationQuestion question, String text) {
        if (text == null || text.isBlank() || text.length() > MAX_ANSWER_CHARS) {
            return null;
        }
        String answer = text.strip();
        String normalized = normalize(answer);
        String optionAnswer = switch (question.field()) {
            case TIME_RANGE, COMPARISON_TIME_RANGE -> switch (normalized) {
                case "last calendar quarter", "previous calendar quarter" -> "last quarter";
                case "this calendar quarter", "current calendar quarter" -> "this quarter";
                case "previous fiscal quarter" -> "last fiscal quarter";
                case "current fiscal quarter" -> "this fiscal quarter";
                default -> normalized;
            };
            default -> normalized;
        };
        var option = question.options().stream().filter(candidate -> normalize(candidate.label()).equals(optionAnswer)
                || normalize(ClarificationOptions.key(candidate)).equals(optionAnswer)).findFirst();
        if (option.isPresent()) {
            return choice(ClarificationOptions.key(option.get()));
        }
        if (question.field() == Field.METRIC || question.field() == Field.DIMENSION) {
            var matches = registry.link(answer);
            if (matches.size() == 1 && normalize(matches.getFirst().phrase()).equals(normalize(answer))) {
                var match = matches.getFirst();
                var linked = question.field() == Field.METRIC ? match.metrics() : match.dimensions();
                return linked.size() == 1 ? allowed(question, linked.iterator().next()) : null;
            }
        }
        if (question.field() == Field.LIMIT && INTEGER.matcher(answer).matches()) {
            return answer.length() <= 5 ? new ClarificationPatch(null, null, null, Integer.valueOf(answer)) : null;
        }
        if (question.field() == Field.TIME_RANGE || question.field() == Field.COMPARISON_TIME_RANGE) {
            var dates = DATES.matcher(answer);
            if (dates.matches()) {
                return new ClarificationPatch(null,
                        new ClarificationPatch.Period("ABSOLUTE", dates.group(1), dates.group(2), null), null, null);
            }
            var days = TRAILING_DAYS.matcher(answer.toLowerCase(Locale.ROOT));
            if (days.matches()) {
                return new ClarificationPatch(null,
                        new ClarificationPatch.Period("LAST_N_DAYS", null, null, Integer.valueOf(days.group(1))), null, null);
            }
        }
        if (question.field() == Field.FILTER) {
            var filter = FILTER.matcher(answer);
            if (filter.matches()) {
                try {
                    JsonNode value = json.readerFor(JsonNode.class)
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                                    DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                            .readValue(filter.group(3));
                    var operator = FilterOperator.valueOf(filter.group(2));
                    if (value == null || value.isArray() != (operator == FilterOperator.IN)) {
                        return null;
                    }
                    var values = value.isArray() ? java.util.stream.StreamSupport
                            .stream(value.spliterator(), false).toList() : List.of(value);
                    return new ClarificationPatch(null, null, new ClarificationPatch.Filter(
                            filter.group(1), operator, values), null);
                } catch (JsonProcessingException exception) {
                    return null;
                }
            }
        }
        String context = "Active field: " + question.field() + ". Allowed choices: "
                + question.options().stream().map(ClarificationOptions::key).toList();
        if (question.field() == Field.FILTER) {
            context += ". Approved filter columns (table.column): " + registry.schema().tables().values().stream()
                    .flatMap(table -> table.columns().keySet().stream().map(column -> table.name() + "." + column))
                    .sorted().toList();
        }
        return gateway.generateStructured(new LlmRequest(LlmRequest.Template.CLARIFICATION_RESOLUTION_V1, answer, context),
                ClarificationPatch.class).value();
    }

    private static ClarificationPatch allowed(ClarificationQuestion question, String key) {
        return question.options().stream().anyMatch(option -> ClarificationOptions.key(option).equals(key))
                ? choice(key) : null;
    }

    private static ClarificationPatch choice(String value) {
        return new ClarificationPatch(value, null, null, null);
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[_\\s]+", " ");
    }
}

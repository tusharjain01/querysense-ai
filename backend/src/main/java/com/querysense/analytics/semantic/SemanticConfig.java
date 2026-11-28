package com.querysense.analytics.semantic;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.semantic.AnalyticsSchema.Relationship;
import com.querysense.analytics.semantic.SemanticDefinitions.Dimension;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

record SemanticConfig(String version, String businessTimezone, Map<String, View> views,
                      List<Relationship> relationships, List<Metric> metrics,
                      List<Dimension> dimensions, Map<String, Targets> synonyms) {
    record View(Set<String> columns, String primaryKey) {
        View {
            columns = Set.copyOf(columns);
        }
    }

    record Targets(Set<String> metrics, Set<String> dimensions) {
        Targets {
            metrics = Set.copyOf(metrics);
            dimensions = Set.copyOf(dimensions);
        }
    }

    SemanticConfig {
        views = Map.copyOf(views);
        relationships = List.copyOf(relationships);
        metrics = List.copyOf(metrics);
        dimensions = List.copyOf(dimensions);
        synonyms = Map.copyOf(synonyms);
    }

    SemanticConfig withTimezoneOverride(String override) {
        return override.isBlank() ? this
                : new SemanticConfig(version, override, views, relationships, metrics, dimensions, synonyms);
    }

    static SemanticConfig load() {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (var input = new ClassPathResource("semantic/catalog.yml").getInputStream()) {
            Object yaml = new Yaml(new SafeConstructor(options)).load(input);
            return new ObjectMapper()
                    .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                            DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                    .convertValue(yaml, SemanticConfig.class);
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("Could not load the semantic catalog", exception);
        }
    }
}

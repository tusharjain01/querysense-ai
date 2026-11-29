package com.querysense.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public record EvaluationCase(
        String id,
        String category,
        String question,
        boolean expectedSupported,
        String expectedOperation,
        String expectedEntity,
        String expectedMetric,
        List<String> expectedDimensions,
        List<String> expectedAmbiguities,
        List<String> answers,
        boolean orderMatters,
        String referenceSql
) {
    public EvaluationCase {
        expectedDimensions = expectedDimensions == null ? List.of() : List.copyOf(expectedDimensions);
        expectedAmbiguities = expectedAmbiguities == null ? List.of() : List.copyOf(expectedAmbiguities);
        answers = answers == null ? List.of() : List.copyOf(answers);
    }

    public static List<EvaluationCase> loadJsonl(Path path, ObjectMapper mapper) throws IOException {
        List<EvaluationCase> cases = new ArrayList<>();
        for (String line : Files.readAllLines(path)) {
            if (!line.isBlank()) {
                cases.add(mapper.readValue(line, EvaluationCase.class));
            }
        }
        return List.copyOf(cases);
    }
}

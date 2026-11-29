package com.querysense.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.evaluation.EvaluationReport.CaseOutcome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Checkpointed, rate-paced evaluation runner that executes baseline and enhanced pipelines,
 * enforces quota caps, resumes from prior JSONL checkpoints, and writes JSON/CSV reports.
 */
public final class EvaluationHarness {
    @FunctionalInterface
    public interface PipelineEvaluator {
        CaseOutcome evaluate(EvaluationCase testCase);
    }

    public record Config(
            String mode,
            boolean liveModelMeasured,
            Duration delayBetweenRequests,
            int maxRequests,
            Path checkpointFile,
            Path reportJsonFile,
            Path reportCsvFile
    ) {
        public Config {
            if (maxRequests < 1) {
                throw new IllegalArgumentException("maxRequests must be >= 1");
            }
            if (delayBetweenRequests == null || delayBetweenRequests.isNegative()) {
                throw new IllegalArgumentException("delayBetweenRequests must be non-negative");
            }
        }
    }

    private final ObjectMapper mapper;

    public EvaluationHarness(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public EvaluationReport run(List<EvaluationCase> cases,
                                PipelineEvaluator baselineEvaluator,
                                PipelineEvaluator enhancedEvaluator,
                                Config config) throws IOException {
        Map<String, CaseOutcome> baselineDone = new HashMap<>();
        Map<String, CaseOutcome> enhancedDone = new HashMap<>();
        loadCheckpoint(config.checkpointFile(), baselineDone, enhancedDone);

        var baseline = runPipeline("baseline", cases, baselineEvaluator, baselineDone, config, config.maxRequests());
        var enhanced = runPipeline("enhanced", cases, enhancedEvaluator, enhancedDone, config, baseline.remaining());

        List<CaseOutcome> baselineOutcomes = orderedOutcomes(cases, baselineDone);
        List<CaseOutcome> enhancedOutcomes = orderedOutcomes(cases, enhancedDone);

        var report = new EvaluationReport(
                config.mode(),
                config.liveModelMeasured() && java.util.stream.Stream.concat(
                        baselineOutcomes.stream(), enhancedOutcomes.stream()).anyMatch(outcome -> outcome.llmCalls() > 0),
                cases.size(),
                EvaluationReport.aggregate(baselineOutcomes, baseline.quotaInterrupted()),
                EvaluationReport.aggregate(enhancedOutcomes, enhanced.quotaInterrupted()));

        if (config.reportJsonFile() != null) {
            report.writeJson(config.reportJsonFile(), mapper);
        }
        if (config.reportCsvFile() != null) {
            report.writeCsv(config.reportCsvFile());
        }
        return report;
    }

    private record PipelineRun(int remaining, boolean quotaInterrupted) {}

    private PipelineRun runPipeline(String pipeline, List<EvaluationCase> cases, PipelineEvaluator evaluator,
                            Map<String, CaseOutcome> completed, Config config, int remainingQuota) throws IOException {
        for (EvaluationCase testCase : cases) {
            if (completed.containsKey(testCase.id())) {
                continue;
            }
            if (remainingQuota <= 0) {
                break;
            }
            CaseOutcome outcome = evaluator.evaluate(testCase);
            if (!pipeline.equals(outcome.pipeline()) || !testCase.id().equals(outcome.caseId())) {
                throw new IllegalArgumentException("Evaluation outcome does not match the requested case and pipeline");
            }
            if (outcome.quotaFailure()) {
                return new PipelineRun(0, true);
            }
            completed.put(testCase.id(), outcome);
            appendCheckpoint(config.checkpointFile(), outcome);
            remainingQuota--;
            pace(config.delayBetweenRequests());
        }
        return new PipelineRun(remainingQuota, false);
    }

    private static List<CaseOutcome> orderedOutcomes(List<EvaluationCase> cases, Map<String, CaseOutcome> done) {
        List<CaseOutcome> ordered = new ArrayList<>(done.size());
        for (EvaluationCase c : cases) {
            CaseOutcome outcome = done.get(c.id());
            if (outcome != null) {
                ordered.add(outcome);
            }
        }
        return ordered;
    }

    private void loadCheckpoint(Path checkpointFile,
                                Map<String, CaseOutcome> baselineDone,
                                Map<String, CaseOutcome> enhancedDone) throws IOException {
        if (checkpointFile == null || !Files.exists(checkpointFile)) {
            return;
        }
        for (String line : Files.readAllLines(checkpointFile)) {
            if (line.isBlank()) {
                continue;
            }
            CaseOutcome outcome = mapper.readValue(line, CaseOutcome.class);
            if ("baseline".equals(outcome.pipeline())) {
                baselineDone.put(outcome.caseId(), outcome);
            } else if ("enhanced".equals(outcome.pipeline())) {
                enhancedDone.put(outcome.caseId(), outcome);
            }
        }
    }

    private void appendCheckpoint(Path checkpointFile, CaseOutcome outcome) throws IOException {
        if (checkpointFile == null) {
            return;
        }
        if (checkpointFile.getParent() != null) {
            Files.createDirectories(checkpointFile.getParent());
        }
        String line = mapper.writeValueAsString(outcome) + System.lineSeparator();
        Files.writeString(checkpointFile, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static void pace(Duration delay) {
        if (delay.isZero()) {
            return;
        }
        try {
            Thread.sleep(delay);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}

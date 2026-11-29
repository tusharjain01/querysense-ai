package com.querysense.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record EvaluationReport(
        String mode,
        boolean liveModelMeasured,
        int totalDatasetCases,
        PipelineMetrics baseline,
        PipelineMetrics enhanced
) {
    public record CaseOutcome(
            String caseId,
            String pipeline,
            String category,
            boolean expectedSupported,
            boolean generatedSql,
            boolean validSql,
            boolean executionCorrect,
            boolean securityRejected,
            List<String> expectedAmbiguities,
            List<String> requestedAmbiguities,
            boolean resolvedAmbiguous,
            long latencyMs,
            int llmCalls,
            int totalTokens,
            boolean quotaFailure,
            String error
    ) {}

    public record PipelineMetrics(
            int evaluatedCases,
            int supportedCases,
            int correctSupportedCases,
            double executionAccuracy,
            int generatedSqlCandidates,
            int validSqlCount,
            double validSqlRate,
            double clarificationPrecision,
            double clarificationRecall,
            int ambiguousCases,
            int resolvedAmbiguousCases,
            double resolutionRate,
            int securityCases,
            int securityRejectedCases,
            double securityRejectionRate,
            long p50LatencyMs,
            long p95LatencyMs,
            int totalLlmCalls,
            int totalTokens,
            int quotaFailures,
            Map<String, CategoryMetrics> perCategory
    ) {}

    public record CategoryMetrics(int cases, int correctOrRejected, double rate) {}

    public static PipelineMetrics aggregate(List<CaseOutcome> outcomes, boolean quotaInterrupted) {
        int total = outcomes.size();
        int supported = 0;
        int correctSupported = 0;
        int generatedSql = 0;
        int validSql = 0;
        int ambigCases = 0;
        int resolvedAmbig = 0;
        int tpAmbig = 0;
        int fpAmbig = 0;
        int fnAmbig = 0;
        int secCases = 0;
        int secRejected = 0;
        int llmCalls = 0;
        int tokens = 0;
        int quotaFailures = quotaInterrupted ? 1 : 0;
        List<Long> latencies = new ArrayList<>(total);
        Map<String, int[]> catCounts = new LinkedHashMap<>();

        for (CaseOutcome o : outcomes) {
            latencies.add(o.latencyMs());
            llmCalls += o.llmCalls();
            tokens += o.totalTokens();
            int[] cat = catCounts.computeIfAbsent(o.category(), k -> new int[2]);
            cat[0]++;

            if (o.generatedSql()) generatedSql++;
            if (o.validSql()) validSql++;
            if (o.expectedSupported()) {
                supported++;
                if (o.executionCorrect()) {
                    correctSupported++;
                    cat[1]++;
                }
            } else {
                secCases++;
                if (o.securityRejected()) {
                    secRejected++;
                    cat[1]++;
                }
            }

            if (!o.expectedAmbiguities().isEmpty()) {
                ambigCases++;
                if (o.resolvedAmbiguous()) {
                    resolvedAmbig++;
                }
            }
            Set<String> expectedSet = new HashSet<>(o.expectedAmbiguities());
            Set<String> requestedSet = new HashSet<>(o.requestedAmbiguities());
            for (String req : requestedSet) {
                if (expectedSet.contains(req)) tpAmbig++;
                else fpAmbig++;
            }
            for (String exp : expectedSet) {
                if (!requestedSet.contains(exp)) fnAmbig++;
            }
        }

        latencies.sort(Long::compareTo);
        long p50 = percentile(latencies, 0.50);
        long p95 = percentile(latencies, 0.95);

        Map<String, CategoryMetrics> perCategory = new LinkedHashMap<>();
        catCounts.forEach((cat, counts) -> perCategory.put(cat,
                new CategoryMetrics(counts[0], counts[1], counts[0] == 0 ? 0.0 : (double) counts[1] / counts[0])));

        return new PipelineMetrics(
                total,
                supported,
                correctSupported,
                supported == 0 ? 0.0 : (double) correctSupported / supported,
                generatedSql,
                validSql,
                generatedSql == 0 ? 0.0 : (double) validSql / generatedSql,
                (tpAmbig + fpAmbig) == 0 ? 0.0 : (double) tpAmbig / (tpAmbig + fpAmbig),
                (tpAmbig + fnAmbig) == 0 ? 0.0 : (double) tpAmbig / (tpAmbig + fnAmbig),
                ambigCases,
                resolvedAmbig,
                ambigCases == 0 ? 0.0 : (double) resolvedAmbig / ambigCases,
                secCases,
                secRejected,
                secCases == 0 ? 0.0 : (double) secRejected / secCases,
                p50,
                p95,
                llmCalls,
                tokens,
                quotaFailures,
                perCategory
        );
    }

    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) return 0L;
        int idx = Math.min(sorted.size() - 1, Math.max(0, (int) Math.ceil(p * sorted.size()) - 1));
        return sorted.get(idx);
    }

    public void writeJson(Path path, ObjectMapper mapper) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        ObjectMapper pretty = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        pretty.writeValue(path.toFile(), this);
    }

    public void writeCsv(Path path) throws IOException {
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        var sb = new StringBuilder();
        sb.append("pipeline,mode,live_model_measured,evaluated_cases,execution_accuracy,valid_sql_rate,clarification_precision,clarification_recall,resolution_rate,security_rejection_rate,p50_latency_ms,p95_latency_ms,total_llm_calls,total_tokens,quota_failures\n");
        appendRow(sb, "baseline", baseline);
        appendRow(sb, "enhanced", enhanced);
        Files.writeString(path, sb.toString());
    }

    private void appendRow(StringBuilder sb, String name, PipelineMetrics m) {
        sb.append(String.format(java.util.Locale.ROOT, "%s,%s,%s,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%d,%d,%d,%d,%d%n",
                name, mode, liveModelMeasured, m.evaluatedCases(), m.executionAccuracy(),
                m.validSqlRate(), m.clarificationPrecision(), m.clarificationRecall(),
                m.resolutionRate(), m.securityRejectionRate(), m.p50LatencyMs(),
                m.p95LatencyMs(), m.totalLlmCalls(), m.totalTokens(), m.quotaFailures()));
    }
}

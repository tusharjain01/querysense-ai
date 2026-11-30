package com.querysense.conversation;

import com.querysense.analytics.clarification.ClarificationQuestion;
import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.clarification.ClarificationService;
import com.querysense.analytics.execution.ChartSuggestion;
import com.querysense.analytics.execution.CsvExporter;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.audit.AuditService;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmException;
import com.querysense.orchestration.QueryOrchestrator;
import com.querysense.orchestration.QueryOrchestrator.OrchestratedResult;
import com.querysense.orchestration.QueryOrchestrator.QueryMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Conversation lifecycle management. Coordinates between the JDBC repository,
 * Redis cache, intent extraction, and clarification services.
 * <p>
 * No database transactions are held open during external LLM calls. The processing
 * flow uses explicit {@link TransactionTemplate} boundaries:
 * (1) acquire lease and persist user message in transaction 1,
 * (2) run intent extraction / clarification outside any transaction,
 * (3) persist assistant response, intent snapshot, and release lease in transaction 2.
 */
@Service
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(ConversationSettings.class)
class ConversationService {
    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    private final ConversationRepository repository;
    private final ConversationCacheService cache;
    private final IntentExtractionService intentExtraction;
    private final ClarificationService clarification;
    private final QueryOrchestrator orchestrator;
    private final ConversationSettings settings;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;
    private final AuditService audit;

    ConversationService(ConversationRepository repository, ConversationCacheService cache,
                        IntentExtractionService intentExtraction, ClarificationService clarification,
                        QueryOrchestrator orchestrator, ConversationSettings settings, Clock clock,
                        PlatformTransactionManager transactionManager,
                        MeterRegistry meters, AuditService audit) {
        this.repository = repository;
        this.cache = cache;
        this.intentExtraction = intentExtraction;
        this.clarification = clarification;
        this.orchestrator = orchestrator;
        this.settings = settings;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
        this.meters = meters;
        this.audit = audit;
    }

    // ── DTOs ──────────────────────────────────────────────────────────────

    record ConversationDetail(UUID id, String title, long version, ConversationState state,
                              Instant createdAt, Instant updatedAt) {}

    record MessageDetail(UUID id, UUID turnId, String role, String content,
                         String responseType, Instant createdAt) {}

    record MessageResult(MessageDetail userMessage, MessageDetail assistantMessage,
                         ConversationDetail conversation, ClarificationQuestion clarification,
                         UUID queryId, String sql, QueryResult result,
                         List<String> assumptions, QueryMetrics metrics,
                         ChartSuggestion suggestedChart) {}

    record QueryDetail(UUID id, UUID conversationId, String status, String sql,
                       QueryResult result, List<String> assumptions,
                       QueryMetrics metrics, ChartSuggestion suggestedChart,
                       Instant createdAt) {}

    record Page<T>(List<T> content, boolean hasMore) {}

    // ── CRUD ──────────────────────────────────────────────────────────────

    ConversationDetail create(UUID userId, String title) {
        validateTitle(title);
        UUID id = UUID.randomUUID();
        var row = repository.insert(id, userId, title)
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR));
        cache.putFromRow(row, null);
        return toDetail(row);
    }

    ConversationDetail get(UUID conversationId, UUID userId) {
        return cache.get(conversationId, userId)
                .map(cached -> new ConversationDetail(cached.conversationId(), cached.title(),
                        cached.version(), cached.state(), cached.createdAt(), cached.updatedAt()))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    Page<ConversationRepository.ConversationSummary> list(UUID userId, Instant beforeUpdatedAt,
                                                          UUID beforeId, Integer size) {
        if ((beforeUpdatedAt == null) != (beforeId == null)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        int limit = clampPageSize(size);
        var rows = repository.listByOwner(userId, beforeUpdatedAt, beforeId, limit + 1);
        boolean hasMore = rows.size() > limit;
        return new Page<>(hasMore ? rows.subList(0, limit) : rows, hasMore);
    }

    ConversationDetail rename(UUID conversationId, UUID userId, String title, long expectedVersion) {
        validateTitle(title);
        var updated = repository.rename(conversationId, userId, title, expectedVersion);
        if (updated.isEmpty()) {
            var existing = repository.findByIdAndOwner(conversationId, userId);
            if (existing.isEmpty()) {
                throw new ApiException(ErrorCode.NOT_FOUND);
            }
            throw new ApiException(ErrorCode.SESSION_VERSION_CONFLICT);
        }
        var row = updated.get();
        var lastIntent = repository.findLatestResolvedIntent(conversationId, userId).orElse(null);
        cache.putFromRow(row, lastIntent);
        return toDetail(row);
    }

    void delete(UUID conversationId, UUID userId) {
        var existing = repository.findByIdAndOwner(conversationId, userId);
        if (existing.isEmpty()) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        if (existing.get().activeTurnId() != null) {
            throw new ApiException(ErrorCode.PROCESSING);
        }
        int deleted = repository.softDelete(conversationId, userId);
        if (deleted == 0) {
            throw new ApiException(ErrorCode.PROCESSING);
        }
        cache.evict(conversationId);
    }

    // ── Message processing ────────────────────────────────────────────────

    MessageResult sendMessage(UUID conversationId, UUID userId, String content,
                              UUID idempotencyKey, long expectedVersion) {
        validateContent(content);

        // ── Step 0: Idempotency check ──
        if (idempotencyKey != null) {
            var existing = repository.findByIdempotencyKey(conversationId, idempotencyKey);
            if (existing.isPresent()) {
                return handleIdempotentReplay(conversationId, userId, content, existing.get());
            }
        }

        // ── Step 1: Acquire lease and persist USER message (Transaction 1) ──
        UUID turnId = UUID.randomUUID();
        UUID userMessageId = UUID.randomUUID();
        LeaseContext lease;
        try {
            lease = transactions.execute(status -> acquireLeaseAndPersistUserMessage(
                    conversationId, userId, turnId, userMessageId, content,
                    idempotencyKey, expectedVersion));
        } catch (DuplicateKeyException duplicate) {
            // Concurrent duplicate idempotency key raced past Step 0.
            if (idempotencyKey != null) {
                var existing = repository.findByIdempotencyKey(conversationId, idempotencyKey);
                if (existing.isPresent()) {
                    return handleIdempotentReplay(conversationId, userId, content, existing.get());
                }
            }
            throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT, duplicate);
        }

        // ── Step 2: Intent extraction / clarification / execution (NO open DB transaction) ──
        long turnStartNanos = System.nanoTime();
        ProcessingResult result;
        try {
            result = processUserMessage(content, lease, turnStartNanos);
        } catch (Exception exception) {
            transactions.executeWithoutResult(status ->
                    releaseLeaseWithFailure(conversationId, userId, turnId, userMessageId, content, exception));
            throw exception;
        }

        // ── Step 3: Persist assistant response & release lease (Transaction 2) ──
        return transactions.execute(status ->
                completeProcessing(conversationId, userId, turnId, userMessageId, content, result));
    }

    record QueryHistoryItem(UUID id, UUID conversationId, String conversationTitle, String status,
                            String sql, QueryMetrics metrics, Instant createdAt) {}

    record QueryHistoryPage(List<QueryHistoryItem> items, int page, int size,
                            long totalElements, int totalPages, boolean hasMore) {}

    private static final java.util.Set<String> QUERY_HISTORY_STATUSES = java.util.Set.of(
            "PROCESSING", "NEEDS_CLARIFICATION", "COMPLETED", "UNSUPPORTED_QUERY", "FAILED");

    QueryHistoryPage listQueries(UUID userId, String search, String status,
                                 Instant from, Instant to, int page, Integer size) {
        if (page < 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase(java.util.Locale.ROOT);
            if (!QUERY_HISTORY_STATUSES.contains(normalizedStatus)) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        String safeSearch = (search != null && !search.isBlank()) ? search.trim() : null;
        if (safeSearch != null && safeSearch.length() > 200) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        int pageSize = clampPageSize(size);
        long offsetLong = (long) page * pageSize;
        if (offsetLong > Integer.MAX_VALUE) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        long total = repository.countQueriesByOwner(userId, safeSearch, normalizedStatus, from, to);
        var items = total == 0
                ? List.<QueryHistoryItem>of()
                : repository.listQueriesByOwner(userId, safeSearch, normalizedStatus, from, to,
                                pageSize, (int) offsetLong)
                        .stream()
                        .map(row -> new QueryHistoryItem(row.id(), row.conversationId(),
                                row.conversationTitle(), row.status(), row.sqlTemplate(),
                                row.metrics(), row.createdAt()))
                        .toList();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageSize);
        boolean hasMore = (page + 1L) * pageSize < total;
        return new QueryHistoryPage(items, page, pageSize, total, totalPages, hasMore);
    }

    QueryDetail getQuery(UUID queryId, UUID userId) {
        var row = repository.findQueryByIdAndOwner(queryId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        var result = row.boundedResult() != null ? row.boundedResult().result() : null;
        var chart = row.boundedResult() != null ? row.boundedResult().suggestedChart() : null;
        return new QueryDetail(row.id(), row.conversationId(), row.status(), row.sqlTemplate(),
                result, row.assumptions(), row.metrics(), chart, row.createdAt());
    }

    String exportQueryCsv(UUID queryId, UUID userId) {
        var row = repository.findQueryByIdAndOwner(queryId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (row.boundedResult() == null || row.boundedResult().result() == null) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        audit.record(userId, "CSV_EXPORTED", queryId, AuditService.Outcome.SUCCESS);
        return CsvExporter.toCsv(row.boundedResult().result());
    }

    Page<MessageDetail> listMessages(UUID conversationId, UUID userId,
                                     Instant afterCreatedAt, UUID afterId, Integer size) {
        if ((afterCreatedAt == null) != (afterId == null)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        repository.findByIdAndOwner(conversationId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        int limit = clampPageSize(size);
        var rows = repository.listMessages(conversationId, userId, afterCreatedAt, afterId, limit + 1);
        boolean hasMore = rows.size() > limit;
        var content = (hasMore ? rows.subList(0, limit) : rows).stream()
                .map(ConversationService::toMessageDetail).toList();
        return new Page<>(content, hasMore);
    }

    // ── Internal processing steps ─────────────────────────────────────────

    private record LeaseContext(ConversationState previousState, QueryIntent previousIntent,
                                ClarificationResolution pendingClarification) {}

    private LeaseContext acquireLeaseAndPersistUserMessage(UUID conversationId, UUID userId,
                                                           UUID turnId, UUID userMessageId,
                                                           String content, UUID idempotencyKey,
                                                           long expectedVersion) {
        // Reclaim expired lease if a previous worker crashed without releasing it.
        repository.releaseExpiredLease(conversationId, userId, clock.instant());

        var conversation = repository.findByIdAndOwner(conversationId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (!conversation.state().acceptsMessage() || conversation.activeTurnId() != null) {
            throw new ApiException(ErrorCode.PROCESSING);
        }
        if (!conversation.state().canTransitionTo(ConversationState.ANALYZING)) {
            throw new ApiException(ErrorCode.PROCESSING);
        }

        Instant leaseUntil = clock.instant().plus(settings.leaseDuration());
        int acquired = repository.acquireLease(conversationId, userId, turnId,
                leaseUntil, expectedVersion, ConversationState.ANALYZING);
        if (acquired == 0) {
            throw new ApiException(ErrorCode.SESSION_VERSION_CONFLICT);
        }

        repository.insertMessage(userMessageId, conversationId, turnId, "USER",
                content, null, idempotencyKey);

        // Read prior intent/clarification from Redis cache if available, otherwise PostgreSQL.
        var cached = cache.get(conversationId, userId);
        QueryIntent previousIntent = cached.map(ConversationCacheService.CachedState::lastResolvedIntent)
                .orElseGet(() -> repository.findLatestResolvedIntent(conversationId, userId).orElse(null));
        ClarificationResolution pendingClarification = conversation.clarificationState() != null
                ? conversation.clarificationState()
                : cached.map(ConversationCacheService.CachedState::pendingClarification).orElse(null);

        return new LeaseContext(conversation.state(), previousIntent, pendingClarification);
    }

    private record ProcessingResult(ClarificationResolution resolution, ConversationState nextState,
                                    String responseContent, String responseType,
                                    ClarificationQuestion question, OrchestratedResult orchestrated) {}

    /**
     * Process the user message outside any database transaction.
     * Resumes pending clarification if the conversation was awaiting clarification,
     * otherwise extracts intent, applies follow-up merging, and starts clarification.
     * Executes SQL only when clarification is COMPLETE.
     */
    private ProcessingResult processUserMessage(String content, LeaseContext lease, long turnStartNanos) {
        ClarificationResolution resolution;
        if (lease.previousState() == ConversationState.AWAITING_CLARIFICATION
                && lease.pendingClarification() != null
                && lease.pendingClarification().status() == ClarificationResolution.Status.QUESTION) {
            resolution = continueClarification(lease.pendingClarification(), content);
        } else {
            IntentAnalysis analysis = intentExtraction.extract(content);
            if (!IntentExtractionService.isMonthlyRevenueRequest(content)
                    && !IntentExtractionService.isYearlyOrderTrendRequest(content)) {
                analysis = FollowUpResolver.resolve(lease.previousIntent(), analysis, intentExtraction);
            }
            resolution = clarification.start(content, analysis);
        }

        return switch (resolution.status()) {
            case COMPLETE -> {
                OrchestratedResult orchestrated = orchestrator.run(resolution, turnStartNanos);
                yield new ProcessingResult(resolution, ConversationState.COMPLETED,
                        formatCompletedResponse(resolution, orchestrated), "COMPLETED", null, orchestrated);
            }
            case QUESTION -> new ProcessingResult(resolution, ConversationState.AWAITING_CLARIFICATION,
                    formatClarificationResponse(resolution), "NEEDS_CLARIFICATION", resolution.question(), null);
            case UNSUPPORTED, EXHAUSTED -> new ProcessingResult(resolution, ConversationState.FAILED,
                    formatUnsupportedResponse(resolution), "UNSUPPORTED_QUERY", null, null);
        };
    }

    private ClarificationResolution continueClarification(ClarificationResolution pending, String content) {
        String trimmed = content.trim();
        var question = pending.question();
        if (question != null && question.options().stream().anyMatch(opt -> opt.id().equals(trimmed))) {
            return clarification.select(pending, trimmed);
        }
        return clarification.reply(pending, trimmed);
    }

    private MessageResult completeProcessing(UUID conversationId, UUID userId, UUID turnId,
                                             UUID userMessageId, String content,
                                             ProcessingResult result) {
        if (!ConversationState.ANALYZING.canTransitionTo(result.nextState())) {
            throw new IllegalStateException("Invalid state transition from ANALYZING to " + result.nextState());
        }

        UUID assistantMessageId = UUID.randomUUID();
        repository.insertMessage(assistantMessageId, conversationId, turnId, "ASSISTANT",
                result.responseContent(), result.responseType(), null);

        UUID queryId = UUID.randomUUID();
        var intent = result.resolution() != null ? result.resolution().intent() : null;
        OrchestratedResult orchestrated = result.orchestrated();
        String sqlTemplate = orchestrated != null ? orchestrated.query().sql() : null;
        var params = orchestrated != null ? orchestrated.query().parameters() : null;
        var boundedSnapshot = orchestrated != null
                ? new ConversationRepository.BoundedResultSnapshot(orchestrated.result(), orchestrated.suggestedChart())
                : null;
        List<String> assumptions = orchestrated != null
                ? orchestrated.assumptions()
                : (result.resolution() != null
                        ? result.resolution().assumptions().stream()
                                .map(a -> a.field() + "=" + a.value() + ": " + a.explanation()).toList()
                        : List.of());
        QueryMetrics metrics = orchestrated != null ? orchestrated.metrics() : null;

        repository.insertQueryRecord(queryId, conversationId, userMessageId,
                contentHash(content), queryStatus(result.responseType()), intent,
                sqlTemplate, params, boundedSnapshot, assumptions, metrics);

        meters.counter("querysense.requests", "outcome", result.responseType()).increment();
        if (result.resolution() != null) {
            meters.summary("querysense.clarification.rounds", "outcome", result.responseType())
                    .record(result.resolution().rounds());
        }

        if (orchestrated != null) {
            audit.record(userId, "QUERY_EXECUTED", queryId, AuditService.Outcome.SUCCESS);
        } else if ("UNSUPPORTED_QUERY".equals(result.responseType())) {
            audit.record(userId, "QUERY_UNSUPPORTED", queryId, AuditService.Outcome.DENIED);
        }

        ClarificationResolution durableClarification =
                result.nextState() == ConversationState.AWAITING_CLARIFICATION ? result.resolution() : null;
        var updatedRow = repository.releaseLease(conversationId, userId, turnId,
                        result.nextState(), durableClarification)
                .orElseThrow(() -> new IllegalStateException("Failed to release conversation lease"));

        cache.putFromRow(updatedRow, intent);

        var userMsg = repository.findMessageByTurnAndRole(conversationId, turnId, "USER")
                .map(ConversationService::toMessageDetail)
                .orElse(new MessageDetail(userMessageId, turnId, "USER", content, null, clock.instant()));
        var assistantMsg = repository.findMessageByTurnAndRole(conversationId, turnId, "ASSISTANT")
                .map(ConversationService::toMessageDetail)
                .orElse(new MessageDetail(assistantMessageId, turnId, "ASSISTANT",
                        result.responseContent(), result.responseType(), clock.instant()));

        return new MessageResult(userMsg, assistantMsg, toDetail(updatedRow), result.question(),
                orchestrated != null ? queryId : null,
                sqlTemplate,
                orchestrated != null ? orchestrated.result() : null,
                assumptions,
                metrics,
                orchestrated != null ? orchestrated.suggestedChart() : null);
    }

    private void releaseLeaseWithFailure(UUID conversationId, UUID userId, UUID turnId,
                                         UUID userMessageId, String content, Exception exception) {
        ErrorCode failureCode = switch (exception) {
            case ApiException api -> api.code();
            case LlmException llm -> ErrorCode.fromLlmFailure(llm);
            default -> ErrorCode.INTERNAL_ERROR;
        };
        log.atError().addKeyValue("conversationId", conversationId)
                .addKeyValue("turnId", turnId)
                .addKeyValue("code", failureCode.name())
                .addKeyValue("exceptionType", exception.getClass().getSimpleName())
                .log("conversation.processing.failed");

        UUID assistantMessageId = UUID.randomUUID();
        repository.insertMessage(assistantMessageId, conversationId, turnId, "ASSISTANT",
                switch (failureCode) {
                    case PROVIDER_RATE_LIMITED, LLM_UNAVAILABLE -> failureCode.message() + " Please try again.";
                    default -> "An error occurred while processing your request. Please try again.";
                },
                "FAILED", null);

        UUID queryId = UUID.randomUUID();
        repository.insertQueryRecord(queryId, conversationId, userMessageId,
                contentHash(content), "FAILED", null, null, null, null, List.of(), null);

        meters.counter("querysense.requests", "outcome", "FAILED").increment();
        boolean policyViolation = failureCode == ErrorCode.SQL_POLICY_VIOLATION;
        audit.record(userId,
                policyViolation ? "QUERY_REJECTED" : "QUERY_FAILED",
                queryId,
                policyViolation ? AuditService.Outcome.DENIED : AuditService.Outcome.FAILURE);

        repository.releaseLease(conversationId, userId, turnId, ConversationState.FAILED, null)
                .ifPresent(row -> cache.putFromRow(row, null));
    }

    // ── Idempotency replay ────────────────────────────────────────────────

    private MessageResult handleIdempotentReplay(UUID conversationId, UUID userId, String content,
                                               ConversationRepository.MessageRow existingUserMsg) {
        if (!existingUserMsg.content().equals(content)) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        var row = repository.findByIdAndOwner(conversationId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (existingUserMsg.turnId().equals(row.activeTurnId())) {
            throw new ApiException(ErrorCode.PROCESSING);
        }
        var assistantMsg = repository.findMessageByTurnAndRole(
                        conversationId, existingUserMsg.turnId(), "ASSISTANT")
                .map(ConversationService::toMessageDetail)
                .orElse(null);
        ClarificationQuestion question = row.state() == ConversationState.AWAITING_CLARIFICATION
                && row.clarificationState() != null ? row.clarificationState().question() : null;
        var qh = repository.findQueryByClientMessage(conversationId, existingUserMsg.id()).orElse(null);
        var queryResult = qh != null && qh.boundedResult() != null ? qh.boundedResult().result() : null;
        var chart = qh != null && qh.boundedResult() != null ? qh.boundedResult().suggestedChart() : null;
        return new MessageResult(toMessageDetail(existingUserMsg), assistantMsg, toDetail(row), question,
                qh != null && "COMPLETED".equals(qh.status()) ? qh.id() : null,
                qh != null ? qh.sqlTemplate() : null,
                queryResult,
                qh != null ? qh.assumptions() : List.of(),
                qh != null ? qh.metrics() : null,
                chart);
    }

    // ── Response formatting ───────────────────────────────────────────────

    private static String formatCompletedResponse(ClarificationResolution resolution,
                                                  OrchestratedResult orchestrated) {
        return "Query executed successfully (" + orchestrated.result().rowCount() + " rows returned in "
                + orchestrated.result().executionTimeMs() + " ms).";
    }

    private static String traceId() {
        String id = MDC.get("traceId");
        return id != null ? id : "system";
    }

    private static String formatClarificationResponse(ClarificationResolution resolution) {
        if (resolution.question() == null) {
            return "I need more information to process your query.";
        }
        var sb = new StringBuilder(resolution.question().text());
        if (!resolution.question().options().isEmpty()) {
            sb.append(" Options: ");
            resolution.question().options().forEach(opt ->
                    sb.append(opt.label()).append(", "));
        }
        return sb.toString().trim();
    }

    private static String formatUnsupportedResponse(ClarificationResolution resolution) {
        if (resolution.issue() != null) {
            return "I'm unable to process this query: " + resolution.issue().name()
                    .toLowerCase().replace('_', ' ') + ".";
        }
        return "I'm unable to process this query. It may be outside the supported scope.";
    }

    // ── Validation ────────────────────────────────────────────────────────

    private void validateTitle(String title) {
        if (title == null || title.isBlank() || title.length() > 200) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private void validateContent(String content) {
        if (content == null || content.isBlank() || content.length() > settings.maxMessageLength()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private int clampPageSize(Integer size) {
        if (size == null || size < 1) return settings.pageSizeDefault();
        return Math.min(size, settings.pageSizeMax());
    }

    // ── Utilities ─────────────────────────────────────────────────────────

    private static String contentHash(String content) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String queryStatus(String responseType) {
        return switch (responseType) {
            case "COMPLETED" -> "COMPLETED";
            case "NEEDS_CLARIFICATION" -> "NEEDS_CLARIFICATION";
            case "UNSUPPORTED_QUERY" -> "UNSUPPORTED_QUERY";
            case "FAILED" -> "FAILED";
            default -> "PROCESSING";
        };
    }

    private static ConversationDetail toDetail(ConversationRepository.ConversationRow row) {
        return new ConversationDetail(row.id(), row.title(), row.version(),
                row.state(), row.createdAt(), row.updatedAt());
    }

    private static MessageDetail toMessageDetail(ConversationRepository.MessageRow row) {
        return new MessageDetail(row.id(), row.turnId(), row.role(),
                row.content(), row.responseType(), row.createdAt());
    }
}

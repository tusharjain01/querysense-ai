package com.querysense.conversation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.execution.ChartSuggestion;
import com.querysense.analytics.execution.QueryResult;
import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.orchestration.QueryOrchestrator.QueryMetrics;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ConversationRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    ConversationRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ── Conversation ──────────────────────────────────────────────────────

    record ConversationRow(UUID id, UUID userId, String title, long version, ConversationState state,
                           UUID activeTurnId, Instant leaseUntil, Instant deletedAt,
                           ClarificationResolution clarificationState,
                           Instant createdAt, Instant updatedAt) {}

    Optional<ConversationRow> insert(UUID id, UUID userId, String title) {
        return jdbc.query("""
                INSERT INTO app.conversations (id, user_id, title) VALUES (?, ?, ?)
                RETURNING id, user_id, title, version, status, active_turn_id, lease_until,
                    deleted_at, clarification_state, created_at, updated_at
                """, this::mapConversation, id, userId, title)
                .stream().findFirst();
    }

    Optional<ConversationRow> findByIdAndOwner(UUID id, UUID userId) {
        return jdbc.query("""
                SELECT id, user_id, title, version, status, active_turn_id, lease_until,
                    deleted_at, clarification_state, created_at, updated_at
                FROM app.conversations WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                """, this::mapConversation, id, userId)
                .stream().findFirst();
    }

    record ConversationSummary(UUID id, String title, long version, ConversationState state,
                               Instant createdAt, Instant updatedAt) {}

    List<ConversationSummary> listByOwner(UUID userId, Instant beforeUpdatedAt, UUID beforeId, int limit) {
        if (beforeUpdatedAt == null) {
            return jdbc.query("""
                    SELECT id, title, version, status, created_at, updated_at
                    FROM app.conversations WHERE user_id = ? AND deleted_at IS NULL
                    ORDER BY updated_at DESC, id DESC LIMIT ?
                    """, ConversationRepository::mapSummary, userId, limit);
        }
        return jdbc.query("""
                SELECT id, title, version, status, created_at, updated_at
                FROM app.conversations WHERE user_id = ? AND deleted_at IS NULL
                    AND (updated_at, id) < (?, ?)
                ORDER BY updated_at DESC, id DESC LIMIT ?
                """, ConversationRepository::mapSummary, userId,
                timestamp(beforeUpdatedAt), beforeId, limit);
    }

    /** Optimistic CAS rename. Returns the updated row on success, empty on version mismatch or not found. */
    Optional<ConversationRow> rename(UUID id, UUID userId, String title, long expectedVersion) {
        return jdbc.query("""
                UPDATE app.conversations SET title = ?, version = version + 1,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND user_id = ? AND deleted_at IS NULL AND version = ?
                RETURNING id, user_id, title, version, status, active_turn_id, lease_until,
                    deleted_at, clarification_state, created_at, updated_at
                """, this::mapConversation, title, id, userId, expectedVersion)
                .stream().findFirst();
    }

    /** Soft delete. Returns 1 on success, 0 when not found, deleted, or active turn exists. */
    int softDelete(UUID id, UUID userId) {
        return jdbc.update("""
                UPDATE app.conversations SET deleted_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                    AND active_turn_id IS NULL
                """, id, userId);
    }

    /**
     * Atomically acquire a processing lease. The CAS checks the expected version and
     * verifies no active turn is already in progress.
     */
    int acquireLease(UUID conversationId, UUID userId, UUID turnId,
                     Instant leaseUntil, long expectedVersion, ConversationState nextState) {
        return jdbc.update("""
                UPDATE app.conversations
                SET status = ?, active_turn_id = ?, lease_until = ?,
                    version = version + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                    AND version = ? AND active_turn_id IS NULL
                """, nextState.name(), turnId, timestamp(leaseUntil),
                conversationId, userId, expectedVersion);
    }

    /** Release the lease, update the conversation state and clarification snapshot, and return the updated row. */
    Optional<ConversationRow> releaseLease(UUID conversationId, UUID userId, UUID turnId,
                                           ConversationState nextState,
                                           ClarificationResolution clarificationState) {
        return jdbc.query("""
                UPDATE app.conversations
                SET status = ?, active_turn_id = NULL, lease_until = NULL,
                    clarification_state = ?::jsonb,
                    version = version + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND user_id = ? AND active_turn_id = ?
                RETURNING id, user_id, title, version, status, active_turn_id, lease_until,
                    deleted_at, clarification_state, created_at, updated_at
                """, this::mapConversation, nextState.name(), toJson(clarificationState),
                conversationId, userId, turnId).stream().findFirst();
    }

    /** Release an expired lease for a specific conversation so it does not remain wedged. */
    int releaseExpiredLease(UUID conversationId, UUID userId, Instant now) {
        return jdbc.update("""
                UPDATE app.conversations
                SET status = 'FAILED', active_turn_id = NULL, lease_until = NULL,
                    clarification_state = NULL,
                    version = version + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND user_id = ? AND deleted_at IS NULL
                    AND active_turn_id IS NOT NULL AND lease_until < ?
                """, conversationId, userId, timestamp(now));
    }

    // ── Messages ──────────────────────────────────────────────────────────

    record MessageRow(UUID id, UUID conversationId, UUID turnId, String role,
                      String content, String responseType, UUID idempotencyKey,
                      Instant createdAt) {}

    Optional<MessageRow> findByIdempotencyKey(UUID conversationId, UUID idempotencyKey) {
        return jdbc.query("""
                SELECT id, conversation_id, turn_id, role, content, response_type,
                    idempotency_key, created_at
                FROM app.messages WHERE conversation_id = ? AND idempotency_key = ?
                """, ConversationRepository::mapMessage, conversationId, idempotencyKey)
                .stream().findFirst();
    }

    Optional<MessageRow> findMessageByTurnAndRole(UUID conversationId, UUID turnId, String role) {
        return jdbc.query("""
                SELECT id, conversation_id, turn_id, role, content, response_type,
                    idempotency_key, created_at
                FROM app.messages WHERE conversation_id = ? AND turn_id = ? AND role = ?
                LIMIT 1
                """, ConversationRepository::mapMessage, conversationId, turnId, role)
                .stream().findFirst();
    }

    void insertMessage(UUID id, UUID conversationId, UUID turnId, String role,
                       String content, String responseType, UUID idempotencyKey) {
        jdbc.update("""
                INSERT INTO app.messages (id, conversation_id, turn_id, role, content,
                    response_type, idempotency_key)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, conversationId, turnId, role, content, responseType, idempotencyKey);
    }

    List<MessageRow> listMessages(UUID conversationId, UUID userId,
                                  Instant afterCreatedAt, UUID afterId, int limit) {
        if (afterCreatedAt == null) {
            return jdbc.query("""
                    SELECT m.id, m.conversation_id, m.turn_id, m.role, m.content,
                        m.response_type, m.idempotency_key, m.created_at
                    FROM app.messages m JOIN app.conversations c ON c.id = m.conversation_id
                    WHERE m.conversation_id = ? AND c.user_id = ? AND c.deleted_at IS NULL
                    ORDER BY m.created_at, m.id LIMIT ?
                    """, ConversationRepository::mapMessage, conversationId, userId, limit);
        }
        return jdbc.query("""
                SELECT m.id, m.conversation_id, m.turn_id, m.role, m.content,
                    m.response_type, m.idempotency_key, m.created_at
                FROM app.messages m JOIN app.conversations c ON c.id = m.conversation_id
                WHERE m.conversation_id = ? AND c.user_id = ? AND c.deleted_at IS NULL
                    AND (m.created_at, m.id) > (?, ?)
                ORDER BY m.created_at, m.id LIMIT ?
                """, ConversationRepository::mapMessage, conversationId, userId,
                timestamp(afterCreatedAt), afterId, limit);
    }

    // ── Query history / intent snapshots / audit ──────────────────────────

    record BoundedResultSnapshot(QueryResult result, ChartSuggestion suggestedChart) {}

    record QueryHistoryRow(UUID id, UUID conversationId, String status, String sqlTemplate,
                           BoundedResultSnapshot boundedResult, List<String> assumptions,
                           QueryMetrics metrics, Instant createdAt) {}

    void insertQueryRecord(UUID id, UUID conversationId, UUID clientMessageId,
                           String requestHash, String status, QueryIntent intent,
                           String sqlTemplate, List<QueryParameter> parameters,
                           BoundedResultSnapshot boundedResult, List<String> assumptions,
                           QueryMetrics metrics) {
        Map<String, Object> paramMap = null;
        if (parameters != null) {
            paramMap = new LinkedHashMap<>();
            for (var p : parameters) {
                paramMap.put(p.name(), Map.of("type", p.type().name(), "value", p.value().toString()));
            }
        }
        jdbc.update("""
                INSERT INTO app.query_history (id, conversation_id, client_message_id,
                    request_hash, status, intent, sql_template, parameters,
                    bounded_result, assumptions, metrics)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?::jsonb)
                """, id, conversationId, clientMessageId, requestHash, status,
                toJson(intent), sqlTemplate, toJson(paramMap),
                toJson(boundedResult), toJson(assumptions), toJson(metrics));
    }

    Optional<QueryHistoryRow> findQueryByIdAndOwner(UUID queryId, UUID userId) {
        return jdbc.query("""
                SELECT qh.id, qh.conversation_id, qh.status, qh.sql_template,
                    qh.bounded_result, qh.assumptions, qh.metrics, qh.created_at
                FROM app.query_history qh
                JOIN app.conversations c ON c.id = qh.conversation_id
                WHERE qh.id = ? AND c.user_id = ? AND c.deleted_at IS NULL
                """, (row, idx) -> new QueryHistoryRow(
                row.getObject("id", UUID.class),
                row.getObject("conversation_id", UUID.class),
                row.getString("status"),
                row.getString("sql_template"),
                parseJson(row.getString("bounded_result"), BoundedResultSnapshot.class),
                parseStringList(row.getString("assumptions")),
                parseJson(row.getString("metrics"), QueryMetrics.class),
                instant(row, "created_at")),
                queryId, userId).stream().findFirst();
    }

    Optional<QueryHistoryRow> findQueryByClientMessage(UUID conversationId, UUID clientMessageId) {
        return jdbc.query("""
                SELECT id, conversation_id, status, sql_template,
                    bounded_result, assumptions, metrics, created_at
                FROM app.query_history
                WHERE conversation_id = ? AND client_message_id = ?
                """, (row, idx) -> new QueryHistoryRow(
                row.getObject("id", UUID.class),
                row.getObject("conversation_id", UUID.class),
                row.getString("status"),
                row.getString("sql_template"),
                parseJson(row.getString("bounded_result"), BoundedResultSnapshot.class),
                parseStringList(row.getString("assumptions")),
                parseJson(row.getString("metrics"), QueryMetrics.class),
                instant(row, "created_at")),
                conversationId, clientMessageId).stream().findFirst();
    }

    Optional<QueryIntent> findLatestResolvedIntent(UUID conversationId, UUID userId) {
        return jdbc.query("""
                SELECT qh.intent
                FROM app.query_history qh JOIN app.conversations c ON c.id = qh.conversation_id
                WHERE qh.conversation_id = ? AND c.user_id = ? AND c.deleted_at IS NULL
                    AND qh.status IN ('COMPLETED', 'NEEDS_CLARIFICATION')
                    AND qh.intent IS NOT NULL
                ORDER BY qh.created_at DESC, qh.id DESC LIMIT 1
                """, (row, idx) -> parseJson(row.getString("intent"), QueryIntent.class),
                conversationId, userId).stream().findFirst();
    }

    record QueryHistorySummaryRow(UUID id, UUID conversationId, String conversationTitle, String status,
                                  String sqlTemplate, QueryMetrics metrics, Instant createdAt) {}

    List<QueryHistorySummaryRow> listQueriesByOwner(UUID userId, String search, String status,
                                                    Instant from, Instant to, int limit, int offset) {
        var sql = new StringBuilder("""
                SELECT qh.id, qh.conversation_id, c.title AS conversation_title,
                    qh.status, qh.sql_template, qh.metrics, qh.created_at
                FROM app.query_history qh JOIN app.conversations c ON c.id = qh.conversation_id
                """);
        var args = new java.util.ArrayList<Object>();
        appendQueryFilters(sql, args, userId, search, status, from, to);
        sql.append(" ORDER BY qh.created_at DESC, qh.id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbc.query(sql.toString(), (row, idx) -> new QueryHistorySummaryRow(
                row.getObject("id", UUID.class),
                row.getObject("conversation_id", UUID.class),
                row.getString("conversation_title"),
                row.getString("status"),
                row.getString("sql_template"),
                parseJson(row.getString("metrics"), QueryMetrics.class),
                instant(row, "created_at")), args.toArray());
    }

    long countQueriesByOwner(UUID userId, String search, String status, Instant from, Instant to) {
        var sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM app.query_history qh JOIN app.conversations c ON c.id = qh.conversation_id
                """);
        var args = new java.util.ArrayList<Object>();
        appendQueryFilters(sql, args, userId, search, status, from, to);
        Long total = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return total == null ? 0L : total;
    }

    private static void appendQueryFilters(StringBuilder sql, List<Object> args, UUID userId,
                                           String search, String status, Instant from, Instant to) {
        sql.append(" WHERE c.user_id = ? AND c.deleted_at IS NULL");
        args.add(userId);
        if (status != null && !status.isBlank()) {
            sql.append(" AND qh.status = ?");
            args.add(status);
        }
        if (from != null) {
            sql.append(" AND qh.created_at >= ?");
            args.add(timestamp(from));
        }
        if (to != null) {
            sql.append(" AND qh.created_at <= ?");
            args.add(timestamp(to));
        }
        if (search != null && !search.isBlank()) {
            String pattern = "%" + escapeLike(search.trim()) + "%";
            sql.append("""
                     AND (c.title ILIKE ? ESCAPE '\\'
                          OR COALESCE(qh.sql_template, '') ILIKE ? ESCAPE '\\'
                          OR COALESCE(qh.intent::text, '') ILIKE ? ESCAPE '\\')
                    """);
            args.add(pattern);
            args.add(pattern);
            args.add(pattern);
        }
    }

    private static String escapeLike(String input) {
        return input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    // ── Mappers ───────────────────────────────────────────────────────────

    private ConversationRow mapConversation(ResultSet row, int idx) throws SQLException {
        return new ConversationRow(
                row.getObject("id", UUID.class),
                row.getObject("user_id", UUID.class),
                row.getString("title"),
                row.getLong("version"),
                ConversationState.valueOf(row.getString("status")),
                row.getObject("active_turn_id", UUID.class),
                instant(row, "lease_until"),
                instant(row, "deleted_at"),
                parseJson(row.getString("clarification_state"), ClarificationResolution.class),
                instant(row, "created_at"),
                instant(row, "updated_at"));
    }

    private static ConversationSummary mapSummary(ResultSet row, int idx) throws SQLException {
        return new ConversationSummary(
                row.getObject("id", UUID.class),
                row.getString("title"),
                row.getLong("version"),
                ConversationState.valueOf(row.getString("status")),
                instant(row, "created_at"),
                instant(row, "updated_at"));
    }

    private static MessageRow mapMessage(ResultSet row, int idx) throws SQLException {
        return new MessageRow(
                row.getObject("id", UUID.class),
                row.getObject("conversation_id", UUID.class),
                row.getObject("turn_id", UUID.class),
                row.getString("role"),
                row.getString("content"),
                row.getString("response_type"),
                row.getObject("idempotency_key", UUID.class),
                instant(row, "created_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private String toJson(Object value) {
        if (value == null) return null;
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("JSON serialization failed", exception);
        }
    }

    private <T> T parseJson(String raw, Class<T> type) {
        if (raw == null) return null;
        try {
            return json.readValue(raw, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("JSON deserialization failed for " + type.getSimpleName(), exception);
        }
    }

    private List<String> parseStringList(String raw) {
        if (raw == null) return List.of();
        try {
            return json.readValue(raw, json.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("JSON deserialization failed for List<String>", exception);
        }
    }
}

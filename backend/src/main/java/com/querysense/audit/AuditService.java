package com.querysense.audit;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Records structured security and lifecycle audit events to PostgreSQL and structured logs
 * without storing secrets, credentials, SQL literals, or query result rows.
 */
@Service
@Profile("!smoke")
public class AuditService {
    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final String TRACE_ID_KEY = "traceId";

    public enum Outcome {
        SUCCESS, DENIED, FAILURE
    }

    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID userId, String action, UUID resourceId, Outcome outcome) {
        String traceId = currentTraceId();
        log.atInfo()
                .addKeyValue("action", action)
                .addKeyValue("outcome", outcome.name())
                .addKeyValue("resourceId", resourceId != null ? resourceId.toString() : "none")
                .addKeyValue("auditTraceId", traceId)
                .log("audit.event");

        try {
            jdbc.update("""
                    INSERT INTO app.audit_events (id, user_id, action, resource_id, outcome, trace_id)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), userId, action, resourceId, outcome.name(), traceId);
        } catch (RuntimeException exception) {
            log.atWarn()
                    .addKeyValue("action", action)
                    .addKeyValue("auditTraceId", traceId)
                    .log("audit.persist_failed");
        }
    }

    private static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID_KEY);
        if (traceId == null || traceId.isBlank()) {
            return UUID.randomUUID().toString();
        }
        return traceId.length() > 64 ? traceId.substring(0, 64) : traceId;
    }
}

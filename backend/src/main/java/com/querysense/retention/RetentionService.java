package com.querysense.retention;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Enforces configurable retention windows for query history, bounded result snapshots,
 * and audit event records.
 */
@Service
@Profile("!smoke")
@EnableConfigurationProperties(RetentionProperties.class)
public class RetentionService {
    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);

    public record RetentionSummary(int snapshotsCleared, int historyDeleted, int auditDeleted) {}

    private final JdbcTemplate jdbc;
    private final RetentionProperties properties;
    private final Clock clock;

    public RetentionService(JdbcTemplate jdbc, RetentionProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = Clock.systemUTC();
    }

    @Scheduled(fixedDelayString = "${querysense.retention.cleanup-interval:PT1H}")
    public void scheduledCleanup() {
        if (!properties.enabled()) {
            return;
        }
        pruneExpiredRecords(clock.instant());
    }

    public RetentionSummary pruneExpiredRecords(Instant now) {
        if (!properties.enabled()) {
            return new RetentionSummary(0, 0, 0);
        }
        Timestamp snapshotCutoff = Timestamp.from(now.minus(properties.resultSnapshotMaxAge()));
        Timestamp historyCutoff = Timestamp.from(now.minus(properties.historyMaxAge()));
        Timestamp auditCutoff = Timestamp.from(now.minus(properties.auditMaxAge()));

        int snapshotsCleared = jdbc.update("""
                UPDATE app.query_history
                SET bounded_result = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE created_at < ? AND bounded_result IS NOT NULL
                """, snapshotCutoff);

        int historyDeleted = jdbc.update("""
                DELETE FROM app.query_history
                WHERE created_at < ?
                """, historyCutoff);

        int auditDeleted = jdbc.update("""
                DELETE FROM app.audit_events
                WHERE created_at < ?
                """, auditCutoff);

        if (snapshotsCleared > 0 || historyDeleted > 0 || auditDeleted > 0) {
            log.atInfo()
                    .addKeyValue("snapshotsCleared", snapshotsCleared)
                    .addKeyValue("historyDeleted", historyDeleted)
                    .addKeyValue("auditDeleted", auditDeleted)
                    .log("retention.cleanup.completed");
        }
        return new RetentionSummary(snapshotsCleared, historyDeleted, auditDeleted);
    }
}

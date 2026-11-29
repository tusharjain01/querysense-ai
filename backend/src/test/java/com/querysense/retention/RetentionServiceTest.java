package com.querysense.retention;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RetentionServiceTest {

    @Test
    void rejectsNonPositiveRetentionDurations() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new RetentionProperties(true, Duration.ZERO, Duration.ofDays(30), Duration.ofDays(180), Duration.ofHours(1)));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new RetentionProperties(true, Duration.ofDays(90), Duration.ofDays(-1), Duration.ofDays(180), Duration.ofHours(1)));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new RetentionProperties(true, Duration.ofDays(90), Duration.ofDays(30), Duration.ZERO, Duration.ofHours(1)));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new RetentionProperties(true, Duration.ofDays(90), Duration.ofDays(30), Duration.ofDays(180), Duration.ZERO));
    }

    @Test
    void skipsCleanupWhenRetentionDisabled() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var props = new RetentionProperties(false, Duration.ofDays(90), Duration.ofDays(30),
                Duration.ofDays(180), Duration.ofHours(1));
        var service = new RetentionService(jdbc, props);

        var summary = service.pruneExpiredRecords(Instant.parse("2026-11-29T10:00:00Z"));

        assertThat(summary).isEqualTo(new RetentionService.RetentionSummary(0, 0, 0));
        verifyNoInteractions(jdbc);
    }

    @Test
    void prunesSnapshotsHistoryAndAuditEventsWithConfiguredCutoffs() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Timestamp.class))).thenReturn(2, 1, 3);
        var props = new RetentionProperties(true, Duration.ofDays(90), Duration.ofDays(30),
                Duration.ofDays(180), Duration.ofHours(1));
        var service = new RetentionService(jdbc, props);
        Instant now = Instant.parse("2026-11-29T10:00:00Z");

        var summary = service.pruneExpiredRecords(now);

        assertThat(summary.snapshotsCleared()).isEqualTo(2);
        assertThat(summary.historyDeleted()).isEqualTo(1);
        assertThat(summary.auditDeleted()).isEqualTo(3);
        verify(jdbc).update(anyString(), eq(Timestamp.from(now.minus(Duration.ofDays(30)))));
        verify(jdbc).update(anyString(), eq(Timestamp.from(now.minus(Duration.ofDays(90)))));
        verify(jdbc).update(anyString(), eq(Timestamp.from(now.minus(Duration.ofDays(180)))));
    }
}

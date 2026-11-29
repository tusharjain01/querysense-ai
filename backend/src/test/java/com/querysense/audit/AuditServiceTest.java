package com.querysense.audit;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditServiceTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void persistsAuditEventWithTruncatedTraceId() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var service = new AuditService(jdbc);
        UUID userId = UUID.randomUUID();
        UUID resourceId = UUID.randomUUID();
        MDC.put("traceId", "x".repeat(80));

        service.record(userId, "QUERY_EXECUTED", resourceId, AuditService.Outcome.SUCCESS);

        verify(jdbc).update(anyString(), any(UUID.class), eq(userId), eq("QUERY_EXECUTED"),
                eq(resourceId), eq("SUCCESS"), eq("x".repeat(64)));
    }

    @Test
    void swallowsPersistenceFailuresSoPrimaryWorkflowIsNotBroken() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        var service = new AuditService(jdbc);

        assertThatCode(() -> service.record(null, "CSV_EXPORTED", null, AuditService.Outcome.DENIED))
                .doesNotThrowAnyException();
    }
}

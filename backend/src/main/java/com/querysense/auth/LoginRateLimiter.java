package com.querysense.auth;

import java.util.OptionalLong;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class LoginRateLimiter {
    private final JdbcTemplate jdbc;
    private final AuthSettings settings;

    LoginRateLimiter(JdbcTemplate jdbc, AuthSettings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    OptionalLong retryAfter(String address) {
        Long wait = jdbc.queryForObject("""
                INSERT INTO app.login_rate_limits AS limits (client_address, attempts, window_until)
                VALUES (CAST(? AS inet), 1, statement_timestamp() + (? * interval '1 second'))
                ON CONFLICT (client_address) DO UPDATE
                SET attempts = CASE WHEN limits.window_until <= statement_timestamp() THEN 1
                                    WHEN limits.attempts > ? THEN limits.attempts
                                    ELSE limits.attempts + 1 END,
                    window_until = CASE WHEN limits.window_until <= statement_timestamp()
                                       THEN excluded.window_until ELSE limits.window_until END
                RETURNING CASE WHEN attempts > ? THEN
                    greatest(1, ceil(extract(epoch FROM window_until - statement_timestamp())))::bigint
                    ELSE 0 END
                """, Long.class, address, settings.loginWindow().toSeconds(),
                settings.loginAttempts(), settings.loginAttempts());
        return wait == null || wait == 0 ? OptionalLong.empty() : OptionalLong.of(wait);
    }

    @Scheduled(fixedDelayString = "${AUTH_RATE_LIMIT_CLEANUP_INTERVAL:PT15M}",
            initialDelayString = "${AUTH_RATE_LIMIT_CLEANUP_INTERVAL:PT15M}")
    void deleteExpiredWindows() {
        jdbc.update("DELETE FROM app.login_rate_limits WHERE window_until <= statement_timestamp()");
    }
}

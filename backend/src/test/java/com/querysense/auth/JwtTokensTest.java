package com.querysense.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokensTest {
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final UUID USER_ID = UUID.randomUUID();

    @Test
    void verifiesSignedTokenAndRejectsAnExpiredOrWrongIssuerToken() {
        var tokens = tokens("querysense", KEY);
        var decoder = tokens.decoder();
        Instant now = Instant.now();
        assertThat(decoder.decode(tokens.issue(USER_ID, now)).getSubject()).isEqualTo(USER_ID.toString());
        assertThatThrownBy(() -> decoder.decode(tokens.issue(USER_ID, now.minusSeconds(301))))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode(tokens("other-issuer", KEY).issue(USER_ID, now)))
                .isInstanceOf(JwtException.class);
        byte[] otherKey = new byte[32];
        otherKey[0] = 7;
        var other = tokens("querysense", Base64.getEncoder().encodeToString(otherKey));
        assertThatThrownBy(() -> decoder.decode(other.issue(USER_ID, now))).isInstanceOf(JwtException.class);
    }

    private static JwtTokens tokens(String issuer, String secret) {
        return new JwtTokens(new AuthSettings(secret, issuer, Duration.ofMinutes(5), Duration.ofDays(7),
                true, 8, Duration.ofMinutes(1)));
    }
}

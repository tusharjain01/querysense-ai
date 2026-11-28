package com.querysense.auth;

import java.time.Duration;
import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("querysense.auth")
record AuthSettings(String jwtSecret, String issuer, Duration accessTtl, Duration refreshTtl,
                    boolean secureCookies, int loginAttempts, Duration loginWindow) {
    AuthSettings {
        if (issuer == null || issuer.isBlank() || accessTtl == null || accessTtl.toSeconds() < 1
                || accessTtl.compareTo(Duration.ofMinutes(15)) > 0 || refreshTtl == null
                || refreshTtl.compareTo(accessTtl) <= 0 || loginAttempts < 1 || loginAttempts > 100_000
                || loginWindow == null || loginWindow.toSeconds() < 1
                || loginWindow.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Invalid authentication settings");
        }
    }

    byte[] signingKey() {
        try {
            byte[] key = Base64.getDecoder().decode(jwtSecret == null ? "" : jwtSecret);
            if (key.length >= 32) {
                return key;
            }
        } catch (IllegalArgumentException ignored) {
            // Report the configuration requirement without including the secret.
        }
        throw new IllegalArgumentException("AUTH_JWT_SECRET must contain at least 32 random bytes in Base64");
    }

    @Override
    public String toString() {
        return "AuthSettings[JWT secret redacted]";
    }
}

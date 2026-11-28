package com.querysense.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("querysense.database")
public record DatabaseProperties(Database app, Database analytics) {
    public record Database(String url, String username, String password,
                           String migrationUsername, String migrationPassword,
                           int maximumPoolSize, Duration connectionTimeout) {
        public Database {
            requireCredential(url, "URL");
            requireCredential(username, "runtime username");
            requireCredential(password, "runtime password");
            if (username.equals(migrationUsername)) {
                throw new IllegalArgumentException("Runtime and migration database roles must differ");
            }
            if (maximumPoolSize < 1 || connectionTimeout == null
                    || connectionTimeout.compareTo(Duration.ofMillis(250)) < 0) {
                throw new IllegalArgumentException("Database pool requires a positive size and a timeout of at least 250ms");
            }
        }

        public void requireMigrationCredentials() {
            requireCredential(migrationUsername, "migration username");
            requireCredential(migrationPassword, "migration password");
        }

        @Override
        public String toString() {
            return "Database[credentials redacted, maximumPoolSize=" + maximumPoolSize + "]";
        }

        private static void requireCredential(String value, String description) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing database " + description);
            }
        }
    }
}

package com.querysense.config;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties("querysense.database")
public record DatabaseProperties(Database app, Database analytics) {
    @ConstructorBinding
    public DatabaseProperties(Database app, Database analytics, String neonUrl) {
        this(resolve(app, neonUrl, "querysense_app"), resolve(analytics, neonUrl, "querysense_analytics"));
    }

    private static Database resolve(Database database, String neonUrl, String name) {
        if (database.url() != null && !database.url().isBlank()) {
            return database;
        }
        URI endpoint;
        try {
            endpoint = URI.create(neonUrl == null ? "" : neonUrl);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("DATABASE_URL must contain a valid direct Neon connection string");
        }
        String host = endpoint.getHost();
        if (!("postgresql".equals(endpoint.getScheme()) || "postgres".equals(endpoint.getScheme()))
                || host == null || !host.toLowerCase(Locale.ROOT).endsWith(".neon.tech")
                || host.toLowerCase(Locale.ROOT).contains("-pooler.")
                || (endpoint.getPort() != -1 && endpoint.getPort() != 5432)) {
            throw new IllegalArgumentException("DATABASE_URL must contain a valid direct Neon connection string");
        }
        String url = "jdbc:postgresql://" + host + "/" + name
                + "?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&channelBinding=require";
        return new Database(url, database.username(), database.password(), database.migrationUsername(),
                database.migrationPassword(), database.maximumPoolSize(), database.connectionTimeout());
    }

    public record Database(String url, String username, String password,
                           String migrationUsername, String migrationPassword,
                           int maximumPoolSize, Duration connectionTimeout) {
        public Database {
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

package com.querysense.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AuthRepository {
    record User(UUID id, String email, String passwordHash, boolean enabled) {
        @Override
        public String toString() { return "User[redacted]"; }
    }
    record RefreshToken(UUID id, UUID familyId, Instant expiresAt, boolean revoked, boolean rotated) {}

    private final JdbcTemplate jdbc;

    AuthRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<User> register(UUID id, String email, String passwordHash) {
        return jdbc.query("""
                INSERT INTO app.users (id, email, password_hash) VALUES (?, ?, ?)
                ON CONFLICT (email) DO NOTHING
                RETURNING id, email, password_hash, enabled
                """, AuthRepository::user, id, email, passwordHash).stream().findFirst();
    }

    Optional<User> findUser(String email) {
        return jdbc.query("""
                SELECT id, email, password_hash, enabled FROM app.users WHERE email = ?
                """, AuthRepository::user, email).stream().findFirst();
    }

    Optional<User> findUser(UUID id) {
        return jdbc.query("""
                SELECT id, email, password_hash, enabled FROM app.users WHERE id = ?
                """, AuthRepository::user, id).stream().findFirst();
    }

    Optional<User> lockUserForRefresh(String hash) {
        return jdbc.query("""
                SELECT u.id, u.email, u.password_hash, u.enabled
                FROM app.users u JOIN app.refresh_tokens t ON u.id = t.user_id
                WHERE t.token_hash = ? FOR UPDATE OF u
                """, AuthRepository::user, hash).stream().findFirst();
    }

    RefreshToken findRefreshToken(String hash) {
        return jdbc.queryForObject("""
                SELECT id, family_id, expires_at, revoked_at IS NOT NULL AS revoked,
                       replaced_by IS NOT NULL AS rotated
                FROM app.refresh_tokens WHERE token_hash = ?
                """, (row, index) -> new RefreshToken(row.getObject("id", UUID.class),
                row.getObject("family_id", UUID.class), row.getObject("expires_at", OffsetDateTime.class).toInstant(),
                row.getBoolean("revoked"), row.getBoolean("rotated")), hash);
    }

    void insertRefreshToken(UUID id, UUID user, UUID family, String hash, Instant now, Instant expires) {
        jdbc.update("""
                INSERT INTO app.refresh_tokens (id, user_id, family_id, token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, user, family, hash, timestamp(now), timestamp(expires));
    }

    void replace(UUID previous, UUID replacement, Instant now) {
        jdbc.update("UPDATE app.refresh_tokens SET revoked_at = greatest(created_at, ?), replaced_by = ? WHERE id = ?",
                timestamp(now), replacement, previous);
    }

    void revokeFamily(UUID user, UUID family, Instant now) {
        jdbc.update("""
                UPDATE app.refresh_tokens SET revoked_at = greatest(created_at, ?)
                WHERE user_id = ? AND family_id = ? AND revoked_at IS NULL
                """, timestamp(now), user, family);
    }

    private static User user(ResultSet row, int index) throws SQLException {
        return new User(row.getObject("id", UUID.class), row.getString("email"),
                row.getString("password_hash"), row.getBoolean("enabled"));
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}

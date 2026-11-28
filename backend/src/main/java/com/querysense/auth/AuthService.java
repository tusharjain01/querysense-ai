package com.querysense.auth;

import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AuthService {
    record UserProfile(UUID id, String email) {}
    record AccessSession(String accessToken, long expiresIn, UserProfile user) {
        @Override
        public String toString() { return "AccessSession[redacted]"; }
    }
    record Session(AccessSession access, String refreshToken, Instant refreshExpiry) {
        @Override
        public String toString() { return "Session[redacted]"; }
    }

    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final AuthRepository repository;
    private final PasswordEncoder passwords;
    private final JwtTokens jwt;
    private final AuthSettings settings;
    private final String dummyHash;
    private final SecureRandom random = new SecureRandom();

    AuthService(AuthRepository repository, PasswordEncoder passwords, JwtTokens jwt, AuthSettings settings) {
        this.repository = repository;
        this.passwords = passwords;
        this.jwt = jwt;
        this.settings = settings;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    UserProfile register(String email, String password) {
        validatePasswordLength(password);
        return repository.register(UUID.randomUUID(), normalize(email), passwords.encode(password))
                .map(AuthService::profile).orElseThrow(() -> new ApiException(ErrorCode.ACCOUNT_EXISTS));
    }

    public Session login(String email, String password) {
        validatePasswordLength(password);
        var user = repository.findUser(normalize(email));
        String hash = user.map(AuthRepository.User::passwordHash).orElse(dummyHash);
        if (!passwords.matches(password, hash) || user.isEmpty() || !user.get().enabled()) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        Instant now = databaseNow();
        return issue(user.get(), UUID.randomUUID(), UUID.randomUUID(), now, now.plus(settings.refreshTtl()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<Session> refresh(String rawToken) {
        if (rawToken == null || !TOKEN_FORMAT.matcher(rawToken).matches()) {
            return Optional.empty();
        }
        String hash = hash(rawToken);
        var user = repository.lockUserForRefresh(hash).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        // Read again after acquiring the shared per-user lock to see a competing rotation's commit.
        var token = repository.findRefreshToken(hash);
        Instant now = databaseNow();
        if (token.rotated() || !user.enabled()) {
            repository.revokeFamily(user.id(), token.familyId(), now);
            return Optional.empty();
        }
        if (token.revoked() || !token.expiresAt().isAfter(now)) {
            return Optional.empty();
        }
        UUID replacement = UUID.randomUUID();
        var session = issue(user, replacement, token.familyId(), now, token.expiresAt());
        repository.replace(token.id(), replacement, now);
        return Optional.of(session);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void logout(String rawToken) {
        if (rawToken == null || !TOKEN_FORMAT.matcher(rawToken).matches()) {
            return;
        }
        String hash = hash(rawToken);
        repository.lockUserForRefresh(hash).ifPresent(user ->
                repository.revokeFamily(user.id(), repository.findRefreshToken(hash).familyId(), databaseNow()));
    }

    private static Instant databaseNow() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    UserProfile currentUser(UUID userId) {
        return repository.findUser(userId).filter(AuthRepository.User::enabled)
                .map(AuthService::profile).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    }

    private Session issue(AuthRepository.User user, UUID id, UUID family, Instant now, Instant expiry) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var access = new AccessSession(jwt.issue(user.id(), now), settings.accessTtl().toSeconds(), profile(user));
        repository.insertRefreshToken(id, user.id(), family, hash(raw), now, expiry);
        return new Session(access, raw, expiry);
    }

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String normalize(String email) {
        String normalized = email.toLowerCase(Locale.ROOT);
        if (normalized.length() > 254) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return normalized;
    }

    private static void validatePasswordLength(String password) {
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(password)
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private static UserProfile profile(AuthRepository.User user) {
        return new UserProfile(user.id(), user.email());
    }
}

package com.querysense.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.intent.QueryIntent;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis cache for active conversation state. PostgreSQL remains the durable source of truth.
 * When Redis is unavailable or the cache expires, state is rehydrated from PostgreSQL.
 */
@Service
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ConversationCacheService {
    private static final Logger log = LoggerFactory.getLogger(ConversationCacheService.class);
    private static final String KEY_PREFIX = "conversation:";

    private final StringRedisTemplate redis;
    private final ConversationRepository repository;
    private final ConversationSettings settings;
    private final ObjectMapper json;
    private final MeterRegistry meters;

    ConversationCacheService(StringRedisTemplate redis, ConversationRepository repository,
                             ConversationSettings settings, ObjectMapper json, MeterRegistry meters) {
        this.redis = redis;
        this.repository = repository;
        this.settings = settings;
        this.json = json;
        this.meters = meters;
    }

    record CachedState(UUID conversationId, UUID userId, String title, ConversationState state,
                       long version, Instant createdAt, Instant updatedAt,
                       QueryIntent lastResolvedIntent,
                       ClarificationResolution pendingClarification) {}

    /**
     * Get cached conversation state, falling back to PostgreSQL on miss or Redis error.
     * Returns empty if the conversation does not exist for the owner.
     */
    Optional<CachedState> get(UUID conversationId, UUID userId) {
        try {
            String raw = redis.opsForValue().get(key(conversationId));
            if (raw != null) {
                var cached = json.readValue(raw, CachedState.class);
                if (cached != null && userId.equals(cached.userId())) {
                    meters.counter("querysense.cache.access", "result", "hit").increment();
                    return Optional.of(cached);
                }
            }
            meters.counter("querysense.cache.access", "result", "miss").increment();
        } catch (Exception exception) {
            meters.counter("querysense.cache.access", "result", "error").increment();
            log.atWarn().addKeyValue("conversationId", conversationId)
                    .log("conversation.cache.read_failed");
        }
        return rehydrate(conversationId, userId);
    }

    /** Write a cache entry with the configured TTL. */
    void put(CachedState state) {
        try {
            String raw = json.writeValueAsString(state);
            redis.opsForValue().set(key(state.conversationId()), raw, settings.cacheTtl());
        } catch (Exception exception) {
            log.atWarn().addKeyValue("conversationId", state.conversationId())
                    .log("conversation.cache.write_failed");
        }
    }

    void putFromRow(ConversationRepository.ConversationRow row, QueryIntent lastResolvedIntent) {
        put(new CachedState(row.id(), row.userId(), row.title(), row.state(), row.version(),
                row.createdAt(), row.updatedAt(), lastResolvedIntent, row.clarificationState()));
    }

    /** Evict the cache entry. */
    void evict(UUID conversationId) {
        try {
            redis.delete(key(conversationId));
        } catch (Exception exception) {
            log.atWarn().addKeyValue("conversationId", conversationId)
                    .log("conversation.cache.evict_failed");
        }
    }

    /** Rehydrate from PostgreSQL and cache the result. */
    Optional<CachedState> rehydrate(UUID conversationId, UUID userId) {
        return repository.findByIdAndOwner(conversationId, userId).map(row -> {
            var intent = repository.findLatestResolvedIntent(conversationId, userId).orElse(null);
            var cached = new CachedState(row.id(), row.userId(), row.title(), row.state(),
                    row.version(), row.createdAt(), row.updatedAt(), intent, row.clarificationState());
            put(cached);
            return cached;
        });
    }

    private static String key(UUID conversationId) {
        return KEY_PREFIX + conversationId;
    }
}

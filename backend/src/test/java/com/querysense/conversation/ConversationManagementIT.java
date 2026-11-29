package com.querysense.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Testcontainers
class ConversationManagementIT {
    private static final String APP_OWNER = "querysense_app_owner";
    private static final String APP_RUNTIME = "querysense_app_runtime";
    private static final String ANALYTICS_OWNER = "querysense_analytics_owner";
    private static final String ANALYTICS_READER = "querysense_analytics_reader";
    private static final String APP_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_PASSWORD = UUID.randomUUID().toString();

    private static final String AUTH = "/api/v1/auth";
    private static final String CONVERSATIONS = "/api/v1/conversations";
    private static final String PASSWORD = "Sufficient-test-password";
    private static final AtomicInteger CLIENT_IP_COUNTER = new AtomicInteger(10);

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("querysense")
            .withEnv("APP_MIGRATION_PASSWORD", APP_OWNER_PASSWORD)
            .withEnv("APP_DB_PASSWORD", APP_PASSWORD)
            .withEnv("ANALYTICS_MIGRATION_PASSWORD", ANALYTICS_OWNER_PASSWORD)
            .withEnv("ANALYTICS_DB_PASSWORD", ANALYTICS_PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("..", "infra", "postgres", "bootstrap.sql").toAbsolutePath()),
                    "/tmp/bootstrap.sql");

    @Container
    @SuppressWarnings("resource")
    private static final GenericContainer<?> REDIS = new GenericContainer<>(
            DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void databases(DynamicPropertyRegistry registry) throws Exception {
        bootstrap();
        loadSchema(ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD),
                "app/V1__application_tables.sql", "app/V2__login_rate_limits.sql",
                "app/V3__conversation_idempotency.sql",
                "app/V4__audit_retention_and_history_indexes.sql");
        loadSchema(ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD),
                "analytics/V1__analytics_tables_and_views.sql");
        properties(registry, "app", APP_RUNTIME, APP_PASSWORD, APP_OWNER, APP_OWNER_PASSWORD);
        properties(registry, "analytics", ANALYTICS_READER, ANALYTICS_PASSWORD,
                ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    private static void loadSchema(JdbcTemplate owner, String... scripts) {
        var resources = java.util.Arrays.stream(scripts)
                .map(script -> new ClassPathResource("db/migration/" + script))
                .toArray(ClassPathResource[]::new);
        new ResourceDatabasePopulator(resources).execute(owner.getDataSource());
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private StringRedisTemplate redis;

    // ── CRUD tests ────────────────────────────────────────────────────────

    @Test
    void createListGetRenameAndDeleteConversation() throws Exception {
        String jwt = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "My first query"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("My first query"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn();
        String conversationId = field(create, "id");

        mvc.perform(get(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("My first query"));

        mvc.perform(get(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversations").isArray())
                .andExpect(jsonPath("$.conversations[0].id").value(conversationId));

        mvc.perform(patch(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "Updated title", "expectedVersion", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Updated title"))
                .andExpect(jsonPath("$.version").value(1));

        mvc.perform(delete(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isNoContent());

        mvc.perform(get(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isNotFound());
    }

    // ── Ownership test ────────────────────────────────────────────────────

    @Test
    void ownershipViolationReturnsNotFound() throws Exception {
        String jwtA = registerAndLogin();
        String jwtB = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Private query"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        mvc.perform(get(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());

        mvc.perform(patch(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwtB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "Stolen", "expectedVersion", 0))))
                .andExpect(status().isNotFound());

        mvc.perform(delete(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());

        mvc.perform(get(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());
    }

    // ── Optimistic version conflict ───────────────────────────────────────

    @Test
    void optimisticVersionConflictOnRename() throws Exception {
        String jwt = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Version test"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        mvc.perform(patch(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "v1", "expectedVersion", 0))))
                .andExpect(status().isOk());

        mvc.perform(patch(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "v1-stale", "expectedVersion", 0))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_VERSION_CONFLICT"));
    }

    // ── Multi-turn conversation & Redis cache rehydration ─────────────────

    @Test
    void multiTurnClarificationSurvivesRedisExpiry() throws Exception {
        String jwt = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Analytics query"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        // Turn 1: ambiguous prompt -> AWAITING_CLARIFICATION
        var turn1 = mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics",
                                "expectedVersion", 0))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userMessage.role").value("USER"))
                .andExpect(jsonPath("$.assistantMessage.role").value("ASSISTANT"))
                .andExpect(jsonPath("$.assistantMessage.responseType").value("NEEDS_CLARIFICATION"))
                .andExpect(jsonPath("$.conversation.status").value("AWAITING_CLARIFICATION"))
                .andExpect(jsonPath("$.clarification.field").value("OPERATION"))
                .andReturn();
        long versionAfterTurn1 = json.readTree(turn1.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        // Simulate Redis cache expiry between turns
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();

        // Turn 2: select operation:LIST -> rehydrates clarification state from PostgreSQL
        var turn2 = mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "operation:LIST",
                                "expectedVersion", versionAfterTurn1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("NEEDS_CLARIFICATION"))
                .andExpect(jsonPath("$.conversation.status").value("AWAITING_CLARIFICATION"))
                .andExpect(jsonPath("$.clarification.field").value("ENTITY"))
                .andReturn();
        long versionAfterTurn2 = json.readTree(turn2.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        // Turn 3: select entity:orders -> COMPLETED
        mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "entity:orders",
                                "expectedVersion", versionAfterTurn2))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.conversation.status").value("COMPLETED"));

        // Verify all 6 messages (3 USER + 3 ASSISTANT) are persisted
        mvc.perform(get(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(6));
    }

    // ── Idempotency key replay & conflict ─────────────────────────────────

    @Test
    void idempotencyKeyReplayAndConflict() throws Exception {
        String jwt = registerAndLogin();

        var create1 = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Idempotency test 1"))))
                .andExpect(status().isCreated()).andReturn();
        String conv1 = field(create1, "id");

        var create2 = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Idempotency test 2"))))
                .andExpect(status().isCreated()).andReturn();
        String conv2 = field(create2, "id");

        UUID idempotencyKey = UUID.randomUUID();

        var first = mvc.perform(post(CONVERSATIONS + "/" + conv1 + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics",
                                "expectedVersion", 0))))
                .andExpect(status().isCreated()).andReturn();

        long currentVersion = json.readTree(first.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        // Replay with same key and same content returns original message
        var replay = mvc.perform(post(CONVERSATIONS + "/" + conv1 + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics",
                                "expectedVersion", currentVersion))))
                .andExpect(status().isCreated()).andReturn();

        assertThat(json.readTree(replay.getResponse().getContentAsString()).path("userMessage").path("id").asText())
                .isEqualTo(json.readTree(first.getResponse().getContentAsString()).path("userMessage").path("id").asText());

        // Same key with different content returns 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post(CONVERSATIONS + "/" + conv1 + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Different question",
                                "expectedVersion", currentVersion))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        // Different conversation can use the same UUID without colliding
        mvc.perform(post(CONVERSATIONS + "/" + conv2 + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", idempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics",
                                "expectedVersion", 0))))
                .andExpect(status().isCreated());
    }

    // ── Redis cache expiry and rehydration ────────────────────────────────

    @Test
    void redisCacheExpiryRehydratesFromPostgres() throws Exception {
        String jwt = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Cache test"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        assertThat(redis.hasKey("conversation:" + conversationId)).isTrue();

        // Flush Redis to simulate cache expiry
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        assertThat(redis.hasKey("conversation:" + conversationId)).isFalse();

        // Get should rehydrate from PostgreSQL and repopulate Redis
        mvc.perform(get(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Cache test"));

        assertThat(redis.hasKey("conversation:" + conversationId)).isTrue();
    }

    // ── Concurrent updates ────────────────────────────────────────────────

    @Test
    void concurrentRenameAndSendMessageDetectConflict() throws Exception {
        String jwt = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Race condition"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        Callable<MvcResult> rename1 = () -> mvc.perform(patch(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "Winner", "expectedVersion", 0))))
                .andReturn();

        Callable<MvcResult> rename2 = () -> mvc.perform(patch(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", "Loser", "expectedVersion", 0))))
                .andReturn();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(rename1);
            var second = executor.submit(rename2);
            var results = java.util.List.of(first.get(15, TimeUnit.SECONDS),
                    second.get(15, TimeUnit.SECONDS));
            assertThat(results).extracting(r -> r.getResponse().getStatus())
                    .containsExactlyInAnyOrder(200, 409);
        }

        // Concurrent sendMessage with same expectedVersion=1 -> one 201, one 409
        Callable<MvcResult> msg1 = () -> mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics", "expectedVersion", 1))))
                .andReturn();

        Callable<MvcResult> msg2 = () -> mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics", "expectedVersion", 1))))
                .andReturn();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(msg1);
            var second = executor.submit(msg2);
            var results = java.util.List.of(first.get(15, TimeUnit.SECONDS),
                    second.get(15, TimeUnit.SECONDS));
            assertThat(results).extracting(r -> r.getResponse().getStatus())
                    .containsExactlyInAnyOrder(201, 409);
        }
    }

    // ── Active turn & expired lease recovery ──────────────────────────────

    @Test
    void cannotDeleteActiveTurnAndReclaimsExpiredLease() throws Exception {
        String jwt = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Active turn"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        var owner = ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD);
        UUID turnId = UUID.randomUUID();
        owner.update("""
                UPDATE app.conversations
                SET active_turn_id = ?, lease_until = CURRENT_TIMESTAMP + interval '5 minutes',
                    status = 'ANALYZING'
                WHERE id = ?::uuid
                """, turnId, conversationId);

        mvc.perform(delete(CONVERSATIONS + "/" + conversationId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROCESSING"));

        // Expire the lease in the past and verify a new message reclaims it
        owner.update("""
                UPDATE app.conversations
                SET lease_until = CURRENT_TIMESTAMP - interval '1 minute'
                WHERE id = ?::uuid
                """, conversationId);

        mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics", "expectedVersion", 1))))
                .andExpect(status().isCreated());
    }

    // ── Authentication required ───────────────────────────────────────────

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mvc.perform(post(CONVERSATIONS)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "Unauthorized"))))
                .andExpect(status().isUnauthorized());

        mvc.perform(get(CONVERSATIONS))
                .andExpect(status().isUnauthorized());
    }

    // ── Pagination ────────────────────────────────────────────────────────

    @Test
    void paginatesConversationList() throws Exception {
        String jwt = registerAndLogin();

        for (int i = 0; i < 3; i++) {
            mvc.perform(post(CONVERSATIONS)
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("title", "Conv " + i))))
                    .andExpect(status().isCreated());
        }

        var page1 = mvc.perform(get(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversations.length()").value(2))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andReturn();

        var node = json.readTree(page1.getResponse().getContentAsString());
        String lastUpdatedAt = node.path("conversations").path(1).path("updatedAt").asText();
        String lastId = node.path("conversations").path(1).path("id").asText();

        mvc.perform(get(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .param("size", "2")
                        .param("beforeUpdatedAt", lastUpdatedAt)
                        .param("beforeId", lastId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversations.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(false));

        // Half-supplied cursor pair is rejected with 400
        mvc.perform(get(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwt)
                        .param("beforeUpdatedAt", lastUpdatedAt))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    // ── State machine transitions ─────────────────────────────────────────

    @Test
    void stateTransitionsAreValidated() {
        assertThat(ConversationState.CREATED.canTransitionTo(ConversationState.ANALYZING)).isTrue();
        assertThat(ConversationState.CREATED.canTransitionTo(ConversationState.COMPLETED)).isFalse();
        assertThat(ConversationState.ANALYZING.canTransitionTo(ConversationState.AWAITING_CLARIFICATION)).isTrue();
        assertThat(ConversationState.ANALYZING.canTransitionTo(ConversationState.COMPLETED)).isTrue();
        assertThat(ConversationState.ANALYZING.canTransitionTo(ConversationState.FAILED)).isTrue();
        assertThat(ConversationState.AWAITING_CLARIFICATION.canTransitionTo(ConversationState.ANALYZING)).isTrue();
        assertThat(ConversationState.AWAITING_CLARIFICATION.canTransitionTo(ConversationState.COMPLETED)).isFalse();
        assertThat(ConversationState.COMPLETED.canTransitionTo(ConversationState.ANALYZING)).isTrue();
        assertThat(ConversationState.COMPLETED.canTransitionTo(ConversationState.COMPLETED)).isFalse();
        assertThat(ConversationState.FAILED.canTransitionTo(ConversationState.ANALYZING)).isTrue();

        assertThat(ConversationState.CREATED.acceptsMessage()).isTrue();
        assertThat(ConversationState.ANALYZING.acceptsMessage()).isFalse();
        assertThat(ConversationState.AWAITING_CLARIFICATION.acceptsMessage()).isTrue();
        assertThat(ConversationState.COMPLETED.acceptsMessage()).isTrue();
        assertThat(ConversationState.FAILED.acceptsMessage()).isTrue();
    }

    @Autowired
    private com.querysense.retention.RetentionService retentionService;

    @Test
    void queryHistorySchemaGlossaryActuatorAndRetentionWorkEndToEnd() throws Exception {
        String ownerToken = registerAndLogin();
        String otherToken = registerAndLogin();

        // Unauthenticated requests to Phase 14 endpoints and non-health Actuator are rejected.
        mvc.perform(get("/api/v1/queries")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/schema")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/schema/glossary")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());

        // Owner runs a completed query.
        var created = mvc.perform(post("/api/v1/conversations")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Revenue Q3\"}"))
                .andExpect(status().isCreated()).andReturn();
        String convId = field(created, "id");
        long version = json.readTree(created.getResponse().getContentAsString()).path("version").asLong();

        var turn1 = mvc.perform(post("/api/v1/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics",
                                "expectedVersion", version,
                                "idempotencyKey", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("NEEDS_CLARIFICATION"))
                .andReturn();
        long versionAfterTurn1 = json.readTree(turn1.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        var turn2 = mvc.perform(post("/api/v1/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "operation:LIST",
                                "expectedVersion", versionAfterTurn1,
                                "idempotencyKey", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("NEEDS_CLARIFICATION"))
                .andReturn();
        long versionAfterTurn2 = json.readTree(turn2.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        mvc.perform(post("/api/v1/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "entity:orders",
                                "expectedVersion", versionAfterTurn2,
                                "idempotencyKey", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"));

        // Owner sees paginated, filtered history; another user sees none.
        mvc.perform(get("/api/v1/queries")
                        .header("Authorization", "Bearer " + ownerToken)
                        .param("page", "0")
                        .param("size", "10")
                        .param("status", "COMPLETED")
                        .param("search", "Revenue"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].conversationTitle").value("Revenue Q3"))
                .andExpect(jsonPath("$.totalElements").value(1));

        mvc.perform(get("/api/v1/queries")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));

        // Approved schema and glossary endpoints return catalog metadata.
        mvc.perform(get("/api/v1/schema")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tables").isArray())
                .andExpect(jsonPath("$.relationships").isArray());

        mvc.perform(get("/api/v1/schema/glossary")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics").isArray())
                .andExpect(jsonPath("$.dimensions").isArray());

        // Authenticated Actuator metrics endpoint exposes recorded Phase 14 Micrometer metrics.
        mvc.perform(get("/actuator/metrics/querysense.requests")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());
        mvc.perform(get("/actuator/metrics/querysense.db.query.duration")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());

        // Retention service runs cleanly against PostgreSQL with V4 runtime permissions.
        var summary = retentionService.pruneExpiredRecords(java.time.Instant.now());
        assertThat(summary.snapshotsCleared()).isZero();
        assertThat(summary.historyDeleted()).isZero();
        assertThat(summary.auditDeleted()).isZero();
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private String registerAndLogin() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        String clientIp = "192.0.2." + CLIENT_IP_COUNTER.incrementAndGet();
        var csrf = csrf();
        mvc.perform(post(AUTH + "/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isCreated());
        var login = mvc.perform(post(AUTH + "/login")
                        .with(request -> {
                            request.setRemoteAddr(clientIp);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        return field(login, "accessToken");
    }

    private record CsrfFixture(jakarta.servlet.http.Cookie cookie, String token) {}

    private CsrfFixture csrf() throws Exception {
        var result = mvc.perform(get(AUTH + "/csrf")).andExpect(status().isOk()).andReturn();
        return new CsrfFixture(result.getResponse().getCookie("querysense_csrf"),
                field(result, "token"));
    }

    private String field(MvcResult result, String name) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).path(name).asText();
    }

    private static JdbcTemplate ownerJdbc(String database, String username, String password) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), username, password));
    }

    private static void bootstrap() throws Exception {
        var result = POSTGRES.execInContainer("psql", "-X", "-U", POSTGRES.getUsername(),
                "-d", POSTGRES.getDatabaseName(), "-f", "/tmp/bootstrap.sql");
        assertThat(result.getExitCode()).withFailMessage("PostgreSQL bootstrap failed").isZero();
    }

    private static String url(String database) {
        return "jdbc:postgresql://%s:%d/querysense_%s"
                .formatted(POSTGRES.getHost(), POSTGRES.getMappedPort(5432), database);
    }

    private static void properties(DynamicPropertyRegistry registry, String database, String user,
                                   String password, String owner, String ownerPassword) {
        String prefix = "querysense.database." + database + ".";
        registry.add(prefix + "url", () -> url(database));
        registry.add(prefix + "username", () -> user);
        registry.add(prefix + "password", () -> password);
        registry.add(prefix + "migration-username", () -> owner);
        registry.add(prefix + "migration-password", () -> ownerPassword);
    }
}

package com.querysense.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.fixture.SyntheticDataGenerator;
import com.querysense.analytics.fixture.SyntheticDataGenerator.Settings;
import com.querysense.llm.ForcedFallbackFixture;
import com.querysense.llm.LlmException;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import com.querysense.llm.LlmResult;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.ArrayList;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Testcontainers
@Import(ForcedFallbackFixture.class)
class EndToEndOrchestrationIT {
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
    private static final String QUERIES = "/api/v1/queries";
    private static final String RANKING_QUESTION = "Which five product categories performed best last calendar quarter?";
    private static final String METRIC_ANSWER = "Use gross profit as the measure. I care about what we earned after "
            + "product costs, not which categories brought in the most sales.";
    private static final String PASSWORD = "Sufficient-test-password";
    private static final AtomicInteger IP_COUNTER = new AtomicInteger(100);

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
        String live = System.getProperty("dialogue.live", "");
        if (!live.isEmpty()) {
            registry.add("querysense.llm.provider", () -> "gemini");
            registry.add("querysense.llm.fallback", () -> "openrouter".equals(live) ? "openrouter" : "none");
            registry.add("querysense.llm.max-attempts", () -> 1);
        }
        var result = POSTGRES.execInContainer("psql", "-X", "-U", POSTGRES.getUsername(),
                "-d", POSTGRES.getDatabaseName(), "-f", "/tmp/bootstrap.sql");
        assertThat(result.getExitCode()).isZero();

        loadSchema(ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD),
                "app/V1__application_tables.sql", "app/V2__login_rate_limits.sql",
                "app/V3__conversation_idempotency.sql",
                "app/V4__audit_retention_and_history_indexes.sql");
        var analyticsOwner = ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        loadSchema(analyticsOwner, "analytics/V1__analytics_tables_and_views.sql");

        // Seed synthetic e-commerce dataset (20 orders) for end-to-end execution.
        new SyntheticDataGenerator(analyticsOwner.getDataSource())
                .generate(new Settings(42, 12, 3, 10, 20, LocalDate.of(2026, 1, 1)));

        properties(registry, "app", APP_RUNTIME, APP_PASSWORD, APP_OWNER, APP_OWNER_PASSWORD);
        properties(registry, "analytics", ANALYTICS_READER, ANALYTICS_PASSWORD,
                ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;

    @TestConfiguration(proxyBeanMethods = false)
    static class OrchestrationFixture {
        @Bean
        @Primary
        Clock dialogueClock() {
            return Clock.fixed(Instant.parse("2025-11-02T12:00:00Z"), ZoneOffset.UTC);
        }

        @Bean
        @Primary
        LlmGateway recentOrdersGateway(@Qualifier("llmGateway") LlmGateway delegate, ObjectMapper mapper) {
            return new LlmGateway() {
                @Override
                public LlmResult<String> generateText(LlmRequest request) {
                    return delegate.generateText(request);
                }

                @Override
                public <T> LlmResult<T> generateStructured(LlmRequest request, Class<T> type) {
                    if ("Check provider truncation".equals(request.userInput())) {
                        throw new LlmException(LlmException.Reason.TRUNCATED_RESPONSE);
                    }
                    if (request.template() == LlmRequest.Template.INTENT_EXTRACTION_V1
                            && "Show recent orders".equals(request.userInput())) {
                        var proposal = mapper.createObjectNode().put("supported", true).put("operation", "LIST")
                                .put("entity", "orders").put("sortDirection", "DESC").put("limit", 3);
                        return new LlmResult<>(mapper.convertValue(proposal, type), "mock", null,
                                new LlmResult.Usage(null, null, null));
                    }
                    if (System.getProperty("dialogue.live", "").isEmpty()) {
                        var fixed = grossProfitProposal(request, mapper);
                        if (fixed != null) {
                            return new LlmResult<>(mapper.convertValue(fixed, type), "mock", null,
                                    new LlmResult.Usage(null, null, null));
                        }
                    }
                    return delegate.generateStructured(request, type);
                }
            };
        }
        private static com.fasterxml.jackson.databind.JsonNode grossProfitProposal(LlmRequest request,
                                                                                    ObjectMapper mapper) {
            if (request.template() == LlmRequest.Template.INTENT_EXTRACTION_V1
                    && request.userInput().equals(RANKING_QUESTION)) {
                var proposal = mapper.createObjectNode().put("supported", true).put("operation", "RANKING")
                        .put("sortDirection", "DESC").put("limit", 5);
                proposal.putArray("dimensions").add("CATEGORY");
                proposal.putObject("timeRange").put("kind", "LAST_QUARTER");
                return proposal;
            }
            if (request.template() == LlmRequest.Template.CLARIFICATION_RESOLUTION_V1
                    && request.userInput().equals(METRIC_ANSWER)) {
                return mapper.createObjectNode().put("choice", "GROSS_PROFIT");
            }
            if (request.template() == LlmRequest.Template.SQL_GENERATION_V1
                    && request.userInput().contains("metric=GROSS_PROFIT")) {
                var proposal = mapper.createObjectNode().put("sql", """
                        SELECT c.category_id, c.name, SUM(oi.quantity * (oi.unit_price - oi.unit_cost)) AS gross_profit
                        FROM analytics.order_items oi
                        JOIN analytics.orders o ON oi.order_id = o.order_id
                        JOIN analytics.products p ON oi.product_id = p.product_id
                        JOIN analytics.categories c ON p.category_id = c.category_id
                        WHERE o.status = :req_status_0 AND o.order_date >= :time_start AND o.order_date < :time_end
                        GROUP BY c.category_id, c.name
                        ORDER BY gross_profit DESC, c.category_id ASC LIMIT :limit
                        """.strip());
                proposal.putArray("parameters").add("req_status_0").add("time_start").add("time_end").add("limit");
                proposal.putArray("assumptions");
                return proposal;
            }
            return null;
        }

    }

    @Test
    void clarifiesAndExecutesTheExactGrossProfitDialogue() throws Exception {
        String authorization = "Bearer " + registerAndLogin();
        var created = mvc.perform(post(CONVERSATIONS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Gross profit by category\"}"))
                .andExpect(status().isCreated()).andReturn();
        String messages = CONVERSATIONS + "/" + field(created, "id") + "/messages";

        var pending = mvc.perform(post(messages).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                                "content", RANKING_QUESTION,
                                "expectedVersion", 0))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.clarification.field").value("METRIC"))
                .andExpect(jsonPath("$.clarification.options[?(@.id == 'metric:GROSS_PROFIT')]").isNotEmpty())
                .andExpect(jsonPath("$.queryId").doesNotExist()).andReturn();
        long version = json.readTree(pending.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        var completed = mvc.perform(post(messages).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                                "content", METRIC_ANSWER,
                                "expectedVersion", version))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.result.rowCount").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.greaterThan(0), org.hamcrest.Matchers.lessThanOrEqualTo(5))))
                .andExpect(jsonPath("$.queryId").isNotEmpty()).andReturn();
        assertThat(field(completed, "sql")).contains(":time_start", ":time_end", ":limit");
    }

    @Test
    void recordsSafeRetryMessageAndReleasesTheTurnWhenProviderOutputIsTruncated() throws Exception {
        String authorization = "Bearer " + registerAndLogin();
        var created = mvc.perform(post(CONVERSATIONS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Provider failure\"}"))
                .andExpect(status().isCreated()).andReturn();
        String conversation = CONVERSATIONS + "/" + field(created, "id");

        mvc.perform(post(conversation + "/messages").header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("content", "Check provider truncation", "expectedVersion", 0))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("LLM_UNAVAILABLE"));
        mvc.perform(get(conversation + "/messages").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[1].responseType").value("FAILED"))
                .andExpect(jsonPath("$.messages[1].content").value(
                        "The AI provider is temporarily unavailable. Please try again."));
        mvc.perform(get(conversation).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));
    }

    @Test
    void vagueRecentOrdersWaitForAWindowAndApplyItInPostgres() throws Exception {
        String question = "Show recent orders";
        String authorization = "Bearer " + registerAndLogin();
        var created = mvc.perform(post(CONVERSATIONS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Recent orders by date\"}"))
                .andExpect(status().isCreated()).andReturn();
        String messages = CONVERSATIONS + "/" + field(created, "id") + "/messages";

        var first = mvc.perform(post(messages).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("content", question, "expectedVersion", 0))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.clarification.field").value("TIME_RANGE"))
                .andExpect(jsonPath("$.queryId").doesNotExist()).andReturn();
        long version = json.readTree(first.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        var completed = mvc.perform(post(messages).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                                "content", "2000-01-01 to 2000-01-02", "expectedVersion", version))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.result.rowCount").value(0))
                .andExpect(jsonPath("$.queryId").isNotEmpty()).andReturn();
        assertThat(field(completed, "sql")).contains("order_date >= :time_start", "order_date < :time_end",
                "order_date DESC", "order_id DESC", "LIMIT :limit");
    }

    @Test
    void runsSuggestedMonthlyOrderTrendWithoutProviderCalls() throws Exception {
        String authorization = "Bearer " + registerAndLogin();
        var created = mvc.perform(post(CONVERSATIONS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Monthly orders\"}"))
                .andExpect(status().isCreated()).andReturn();

        var turn = mvc.perform(post(CONVERSATIONS + "/" + field(created, "id") + "/messages")
                        .header("Authorization", authorization).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Monthly order count trend this year\",\"expectedVersion\":0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.metrics.llmCalls").value(0))
                .andExpect(jsonPath("$.result.columns[0].name").value("period"))
                .andExpect(jsonPath("$.result.columns[1].name").value("order_count")).andReturn();
        assertThat(field(turn, "sql")).contains("date_trunc('month'", "COUNT(DISTINCT analytics.orders.order_id)",
                "order_date >= :time_start", "order_date < :time_end", "GROUP BY period ORDER BY period ASC");

        var businessZone = ZoneId.of("Asia/Kolkata");
        var expected = new TreeMap<YearMonth, Long>();
        ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD).query(
                "SELECT order_date FROM ecommerce.orders WHERE status = 'COMPLETED'",
                rs -> {
                    var localDate = rs.getObject(1, OffsetDateTime.class).atZoneSameInstant(businessZone);
                    if (localDate.getYear() == 2025) {
                        expected.merge(YearMonth.from(localDate), 1L, Long::sum);
                    }
                });
        assertThat(expected).isNotEmpty();
        var rows = json.readTree(turn.getResponse().getContentAsString()).path("result").path("rows");
        var counts = new ArrayList<Long>();
        for (var row : rows) {
            counts.add(row.path(1).asLong());
        }
        assertThat(counts).containsExactlyElementsOf(expected.values());
    }

    @Test
    void totalsLastMonthsRevenueThroughTheApiWithoutProviderCalls() throws Exception {
        String authorization = "Bearer " + registerAndLogin();
        var created = mvc.perform(post(CONVERSATIONS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Monthly revenue\"}"))
                .andExpect(status().isCreated()).andReturn();

        var turn = mvc.perform(post(CONVERSATIONS + "/" + field(created, "id") + "/messages")
                        .header("Authorization", authorization).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"What is our total revenue last month?\",\"expectedVersion\":0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.metrics.llmCalls").value(0))
                .andExpect(jsonPath("$.result.columns[0].name").value("revenue"))
                .andExpect(jsonPath("$.result.rowCount").value(1)).andReturn();
        assertThat(field(turn, "sql")).contains("SUM(analytics.orders.total_amount)",
                "order_date >= :time_start", "order_date < :time_end", "status = :req_status_0");
    }

    @Test
    void listsRecentOrdersThroughTheApiWithoutDateClarification() throws Exception {
        String authorization = "Bearer " + registerAndLogin();
        var created = mvc.perform(post(CONVERSATIONS).header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Recent orders\"}"))
                .andExpect(status().isCreated()).andReturn();
        String id = field(created, "id");

        var turn = mvc.perform(post(CONVERSATIONS + "/" + id + "/messages")
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"List the 3 most recent orders.\",\"expectedVersion\":0}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.result.rowCount").value(3))
                .andExpect(jsonPath("$.metrics.llmCalls").value(0))
                .andExpect(jsonPath("$.queryId").isNotEmpty()).andReturn();
        assertThat(field(turn, "sql")).contains("order_date DESC", "order_id DESC", "LIMIT :limit");
        mvc.perform(get(QUERIES + "/" + field(turn, "queryId") + "/export")
                        .header("Authorization", authorization))
                .andExpect(status().isOk());
    }

    @Test
    void ambiguousPromptThroughClarificationToSafeExecutionReloadAndCsvExport() throws Exception {
        String jwtA = registerAndLogin();
        String jwtB = registerAndLogin();

        var create = mvc.perform(post(CONVERSATIONS)
                        .header("Authorization", "Bearer " + jwtA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", "E2E Orders Query"))))
                .andExpect(status().isCreated()).andReturn();
        String conversationId = field(create, "id");

        // Turn 1: Ambiguous question -> NEEDS_CLARIFICATION (no SQL generated or executed)
        var turn1 = mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwtA)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "Show analytics",
                                "expectedVersion", 0))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("NEEDS_CLARIFICATION"))
                .andExpect(jsonPath("$.clarification.field").value("OPERATION"))
                .andExpect(jsonPath("$.queryId").doesNotExist())
                .andExpect(jsonPath("$.sql").doesNotExist())
                .andReturn();
        long v1 = json.readTree(turn1.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        // Turn 2: Clarify operation:LIST
        var turn2 = mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwtA)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "operation:LIST",
                                "expectedVersion", v1))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("NEEDS_CLARIFICATION"))
                .andReturn();
        long v2 = json.readTree(turn2.getResponse().getContentAsString())
                .path("conversation").path("version").asLong();

        // Turn 3: Clarify entity:orders -> executes validated SQL against PostgreSQL analytics.orders
        UUID turn3IdempotencyKey = UUID.randomUUID();
        var turn3 = mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwtA)
                        .header("Idempotency-Key", turn3IdempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "entity:orders",
                                "expectedVersion", v2))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assistantMessage.responseType").value("COMPLETED"))
                .andExpect(jsonPath("$.conversation.status").value("COMPLETED"))
                .andExpect(jsonPath("$.queryId").isNotEmpty())
                .andExpect(jsonPath("$.sql").isNotEmpty())
                .andExpect(jsonPath("$.result.rowCount").value(20))
                .andExpect(jsonPath("$.result.truncated").value(false))
                .andExpect(jsonPath("$.result.columns.length()").value(5))
                .andExpect(jsonPath("$.metrics.llmCalls").value(1))
                .andReturn();

        var turn3Json = json.readTree(turn3.getResponse().getContentAsString());
        String queryId = turn3Json.path("queryId").asText();
        long v3 = turn3Json.path("conversation").path("version").asLong();

        // Idempotent replay of Turn 3 returns the exact same queryId and result without rerunning SQL
        mvc.perform(post(CONVERSATIONS + "/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + jwtA)
                        .header("Idempotency-Key", turn3IdempotencyKey.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "content", "entity:orders",
                                "expectedVersion", v3))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.queryId").value(queryId))
                .andExpect(jsonPath("$.result.rowCount").value(20));

        // Reload persisted query snapshot via GET /api/v1/queries/{id}
        mvc.perform(get(QUERIES + "/" + queryId)
                        .header("Authorization", "Bearer " + jwtA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(queryId))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.rowCount").value(20));

        // Non-owner cannot view or export query
        mvc.perform(get(QUERIES + "/" + queryId)
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());
        mvc.perform(get(QUERIES + "/" + queryId + "/export")
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());

        // Owner CSV export succeeds with attachment header
        var csvResponse = mvc.perform(get(QUERIES + "/" + queryId + "/export")
                        .header("Authorization", "Bearer " + jwtA))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("query-" + queryId + ".csv")))
                .andReturn();
        String csv = csvResponse.getResponse().getContentAsString();
        assertThat(csv).startsWith("order_id,customer_id,order_date,status,total_amount\r\n");
        assertThat(csv.split("\r\n")).hasSize(21); // header + 20 rows

        // Verify audit events were persisted in PostgreSQL
        var appOwner = ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD);
        assertThat(appOwner.queryForObject(
                "SELECT count(*) FROM app.audit_events WHERE resource_id = ?::uuid AND action = 'QUERY_EXECUTED'",
                Long.class, queryId)).isEqualTo(1L);
        assertThat(appOwner.queryForObject(
                "SELECT count(*) FROM app.audit_events WHERE resource_id = ?::uuid AND action = 'CSV_EXPORTED'",
                Long.class, queryId)).isEqualTo(1L);
    }

    private String registerAndLogin() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        String ip = "192.0.2." + IP_COUNTER.incrementAndGet();
        var csrfResult = mvc.perform(get(AUTH + "/csrf")).andExpect(status().isOk()).andReturn();
        var csrfCookie = csrfResult.getResponse().getCookie("querysense_csrf");
        String csrfToken = field(csrfResult, "token");

        mvc.perform(post(AUTH + "/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(csrfCookie).header("X-XSRF-TOKEN", csrfToken)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isCreated());
        var login = mvc.perform(post(AUTH + "/login")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .cookie(csrfCookie).header("X-XSRF-TOKEN", csrfToken)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        return field(login, "accessToken");
    }

    private String field(MvcResult result, String name) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).path(name).asText();
    }

    private static void loadSchema(JdbcTemplate owner, String... scripts) {
        var resources = java.util.Arrays.stream(scripts)
                .map(script -> new ClassPathResource("db/migration/" + script))
                .toArray(ClassPathResource[]::new);
        new ResourceDatabasePopulator(resources).execute(owner.getDataSource());
    }

    private static JdbcTemplate ownerJdbc(String database, String username, String password) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), username, password));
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

package com.querysense.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.clarification.ClarificationService;
import com.querysense.analytics.fixture.SyntheticDataGenerator;
import com.querysense.analytics.intent.IntentAnalysis;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.fixture.SyntheticDataGenerator.Settings;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.SchemaRegistryService;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Testcontainers
class PostgresFoundationIT {
    private static final String APP_OWNER = "querysense_app_owner";
    private static final String APP_RUNTIME = "querysense_app_runtime";
    private static final String ANALYTICS_OWNER = "querysense_analytics_owner";
    private static final String ANALYTICS_READER = "querysense_analytics_reader";
    private static final String APP_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_PASSWORD = UUID.randomUUID().toString();
    private static final LocalDate ANCHOR = LocalDate.of(2026, 1, 1);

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

    @DynamicPropertySource
    static void databases(DynamicPropertyRegistry registry) throws Exception {
        bootstrap();
        bootstrap();
        loadSchema(ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD),
                "app/V1__application_tables.sql", "app/V2__login_rate_limits.sql");
        loadSchema(ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD),
                "analytics/V1__analytics_tables_and_views.sql");
        properties(registry, "app", APP_RUNTIME, APP_PASSWORD, APP_OWNER, APP_OWNER_PASSWORD);
        properties(registry, "analytics", ANALYTICS_READER, ANALYTICS_PASSWORD,
                ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
    }

    private static void loadSchema(JdbcTemplate owner, String... scripts) {
        var resources = java.util.Arrays.stream(scripts)
                .map(script -> new ClassPathResource("db/migration/" + script))
                .toArray(ClassPathResource[]::new);
        new ResourceDatabasePopulator(resources).execute(owner.getDataSource());
    }

    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "Sufficient-test-password";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private SchemaRegistryService schemaRegistry;

    @Test
    void extractsIntentThroughTheConfiguredMockGateway(@Autowired IntentExtractionService extraction) {
        var result = extraction.extract("Help me analyze the store");
        assertThat(result.status()).isEqualTo(IntentAnalysis.Status.AMBIGUOUS);
        assertThat(result.intent().operation()).isNull();
        assertThat(result.ambiguities()).hasSize(1);
    }

    @Test
    void completesClarificationThroughSpringStrategiesAndTheLiveSemanticCatalog(
            @Autowired IntentExtractionService extraction, @Autowired ClarificationService clarification) {
        String question = "Show analytics";
        var initial = clarification.start(question, extraction.extract(question));
        var list = clarification.select(initial, "operation:LIST");
        var completed = clarification.select(list, "entity:orders");
        assertThat(completed.status()).isEqualTo(ClarificationResolution.Status.COMPLETE);
        assertThat(completed.requireCompleteIntent().entity()).isEqualTo("orders");
        assertThat(completed.assumptions()).hasSize(1);
    }

    @Test
    void extractsApprovedMetadataAndKeepsSnapshotWhenRefreshFails(
            @Autowired @Qualifier("analyticsJdbcTemplate") NamedParameterJdbcTemplate analytics) throws Exception {
        var schema = schemaRegistry.schema();
        assertThat(schema.tables()).containsOnlyKeys("orders", "order_items", "products", "categories", "customers");
        var orders = schema.tables().get("orders");
        assertThat(orders.primaryKey()).containsExactly("order_id");
        var amount = orders.columns().get("total_amount");
        assertThat(amount.type()).isEqualTo(DataType.NUMERIC);
        assertThat(amount.precision()).isEqualTo(14);
        assertThat(amount.scale()).isEqualTo(2);
        assertThat(schema.relationships()).hasSize(4);

        String context = schemaRegistry.promptContext(Map.of("GROSS_PROFIT", Set.of("CATEGORY")));
        assertThat(context).contains("sum(x * (y - z))", "analytics.order_items.unit_cost",
                        "analytics.products.category_id -> analytics.categories.category_id", "COMPLETED")
                .doesNotContain("total_amount", "analytics.customers", "ecommerce", "app.users");

        var owner = ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        owner.execute("REVOKE SELECT ON analytics.categories FROM querysense_analytics_reader");
        try {
            // REFERENCES exposes column metadata without permitting reads.
            owner.execute("GRANT REFERENCES ON analytics.categories TO querysense_analytics_reader");
            assertThat(analytics.getJdbcOperations().queryForObject("""
                    SELECT count(*) FROM information_schema.columns c
                    JOIN information_schema.views v USING (table_catalog, table_schema, table_name)
                    WHERE c.table_schema = 'analytics' AND c.table_name = 'categories'
                    """, Long.class)).isEqualTo(2L);
            assertThatThrownBy(schemaRegistry::refresh).isInstanceOf(IllegalStateException.class);
            assertThat(schemaRegistry.schema()).isSameAs(schema);
        } finally {
            owner.execute("REVOKE REFERENCES ON analytics.categories FROM querysense_analytics_reader");
            owner.execute("GRANT SELECT ON analytics.categories TO querysense_analytics_reader");
        }
        schemaRegistry.refresh();
        assertThat(schemaRegistry.schema()).isEqualTo(schema).isNotSameAs(schema);
    }

    @Test
    void registersValidatesAndAuthenticatesUsingPrivatePasswordStorage() throws Exception {
        var csrf = csrf();
        String email = "auth-" + UUID.randomUUID() + "@example.invalid";
        mvc.perform(authPost("/register", csrf).content(credentials(email, "short")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors[0].field").value("password"));
        mvc.perform(authPost("/register", csrf).content(credentials(email, "é".repeat(40))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(authPost("/register", csrf).content(credentials(email.toUpperCase(java.util.Locale.ROOT), PASSWORD)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(authPost("/register", csrf).content(credentials(email, PASSWORD)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_EXISTS"));

        mvc.perform(get(AUTH + "/me")).andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get(AUTH + "/me").header("Authorization", "Bearer invalid.private.token"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(authPost("/login", csrf).content(credentials(email, "incorrect")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        var login = login(csrf, email);
        String jwt = field(login, "accessToken");
        Cookie refresh = refreshCookie(login);
        assertThat(login.getResponse().getHeader("Set-Cookie"))
                .contains("HttpOnly", "SameSite=Strict", "Secure", "Path=/api/v1/auth");
        assertThat(login.getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(login.getResponse().getContentAsString()).doesNotContain(refresh.getValue(), PASSWORD);
        mvc.perform(get(AUTH + "/me").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));

        var owner = ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD);
        String passwordHash = owner.queryForObject(
                "SELECT password_hash FROM app.users WHERE email = ?", String.class, email);
        assertThat(passwordHash).startsWith("$2a$12$").doesNotContain(PASSWORD);
        assertThat(owner.queryForObject("""
                SELECT token_hash FROM app.refresh_tokens JOIN app.users ON users.id = refresh_tokens.user_id
                WHERE email = ?
                """, String.class, email)).matches("[a-f0-9]{64}").isNotEqualTo(refresh.getValue());
    }

    @Test
    void requiresCsrfForCookieEndpointsAndRevokesRefreshFamilies(@Autowired TestRestTemplate client) throws Exception {
        var csrfHeaders = client.getForEntity(AUTH + "/csrf", String.class).getHeaders();
        assertThat(csrfHeaders.getFirst("Set-Cookie")).contains("HttpOnly", "SameSite=Strict", "Secure");
        var csrf = csrf();
        String email = register(csrf);
        var first = refreshCookie(login(csrf, email));
        mvc.perform(post(AUTH + "/refresh").cookie(first))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(post(AUTH + "/logout").cookie(first).header("X-XSRF-TOKEN", csrf.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(post(AUTH + "/refresh").cookie(first, csrf.cookie()).param("_csrf", csrf.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        var rotated = mvc.perform(authPost("/refresh", csrf).cookie(first)).andExpect(status().isOk()).andReturn();
        var successor = refreshCookie(rotated);
        assertThat(successor.getValue()).isNotEqualTo(first.getValue());
        mvc.perform(authPost("/refresh", csrf).cookie(first)).andExpect(status().isUnauthorized())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
        mvc.perform(authPost("/refresh", csrf).cookie(successor)).andExpect(status().isUnauthorized());

        var independent = refreshCookie(login(csrf, email));
        mvc.perform(authPost("/logout", csrf).cookie(independent))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")));
        mvc.perform(authPost("/refresh", csrf).cookie(independent)).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRejectsExpiredTokensWithoutCreatingASuccessor() throws Exception {
        var csrf = csrf();
        String email = register(csrf);
        var refresh = refreshCookie(login(csrf, email));
        var owner = ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD);
        assertThat(owner.update("""
                UPDATE app.refresh_tokens
                SET created_at = statement_timestamp() - interval '2 seconds',
                    expires_at = statement_timestamp() - interval '1 second'
                WHERE user_id = (SELECT id FROM app.users WHERE email = ?)
                """, email)).isEqualTo(1);

        mvc.perform(authPost("/refresh", csrf).cookie(refresh))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(owner.queryForObject("""
                SELECT count(*) FROM app.refresh_tokens
                WHERE user_id = (SELECT id FROM app.users WHERE email = ?)
                """, Long.class, email)).isEqualTo(1);
    }

    @Test
    void simultaneousRefreshesReturnOneSuccessAndRevokeTheReplayedFamily() throws Exception {
        var csrf = csrf();
        var original = refreshCookie(login(csrf, register(csrf)));
        Callable<MvcResult> refresh = () -> mvc.perform(authPost("/refresh", csrf).cookie(original)).andReturn();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(refresh);
            var second = executor.submit(refresh);
            var replies = java.util.List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(replies).extracting(reply -> reply.getResponse().getStatus())
                    .containsExactlyInAnyOrder(200, 401);
            var success = replies.stream().filter(reply -> reply.getResponse().getStatus() == 200).findFirst().orElseThrow();
            mvc.perform(authPost("/refresh", csrf).cookie(refreshCookie(success))).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void limitsLoginAttemptsByAddressAndReportsRetryAfter() throws Exception {
        var csrf = csrf();
        String email = "nonexistent@example.invalid";
        for (int attempt = 0; attempt < 8; attempt++) {
            mvc.perform(authPost("/login", csrf).content(credentials(email, PASSWORD)).with(request -> {
                request.setRemoteAddr("192.0.2.9");
                return request;
            })).andExpect(status().isUnauthorized());
        }
        mvc.perform(authPost("/login", csrf).content(credentials(email, PASSWORD)).with(request -> {
            request.setRemoteAddr("192.0.2.9");
            return request;
        })).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"));
        ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD).update("""
                UPDATE app.login_rate_limits SET window_until = statement_timestamp() - interval '1 second'
                WHERE client_address = '192.0.2.9'
                """);
        mvc.perform(authPost("/login", csrf).content(credentials(email, PASSWORD)).with(request -> {
            request.setRemoteAddr("192.0.2.9");
            return request;
        })).andExpect(status().isUnauthorized());
    }

    private record CsrfFixture(Cookie cookie, String token) {}

    private CsrfFixture csrf() throws Exception {
        var result = mvc.perform(get(AUTH + "/csrf")).andExpect(status().isOk()).andReturn();
        assertThat(result.getResponse().getHeader("Set-Cookie")).contains("HttpOnly", "Secure");
        return new CsrfFixture(result.getResponse().getCookie("querysense_csrf"), field(result, "token"));
    }

    private static MockHttpServletRequestBuilder authPost(String route, CsrfFixture csrf) {
        return post(AUTH + route).contentType(MediaType.APPLICATION_JSON)
                .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token());
    }

    private String register(CsrfFixture csrf) throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        mvc.perform(authPost("/register", csrf).content(credentials(email, PASSWORD))).andExpect(status().isCreated());
        return email;
    }

    private MvcResult login(CsrfFixture csrf, String email) throws Exception {
        return mvc.perform(authPost("/login", csrf).content(credentials(email, PASSWORD))).andExpect(status().isOk()).andReturn();
    }

    private static Cookie refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("querysense_refresh");
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private String field(MvcResult result, String name) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).path(name).asText();
    }

    private String credentials(String email, String password) throws Exception {
        return json.writeValueAsString(java.util.Map.of("email", email, "password", password));
    }

    @Test
    void readinessChecksRuntimeGrantsWhileLivenessStaysUp(@Autowired TestRestTemplate client) {
        assertRuntimeGrantRequired(client, ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD),
                "app.users", APP_RUNTIME);
        assertRuntimeGrantRequired(client, ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD),
                "analytics.orders", ANALYTICS_READER);
    }

    private void assertRuntimeGrantRequired(TestRestTemplate client, JdbcTemplate owner, String relation, String role) {
        assertThat(client.getForEntity("/actuator/health/readiness", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        owner.execute("REVOKE SELECT ON " + relation + " FROM " + role);
        try {
            var readiness = client.getForEntity("/actuator/health/readiness", String.class);
            assertThat(readiness.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(readiness.getBody()).isEqualTo("{\"status\":\"DOWN\"}");
            assertThat(client.getForEntity("/actuator/health/liveness", String.class).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        } finally {
            owner.execute("GRANT SELECT ON " + relation + " TO " + role);
        }
        assertThat(client.getForEntity("/actuator/health/readiness", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void usesPreparedSchemasAndRestrictedRuntimeCredentials(
            @Autowired @Qualifier("appDataSource") DataSource appDataSource,
            @Autowired NamedParameterJdbcTemplate applicationJdbc,
            @Autowired @Qualifier("analyticsJdbcTemplate") NamedParameterJdbcTemplate analytics,
            @Autowired @Qualifier("analyticsTransactionManager") JdbcTransactionManager analyticsTransactions) {
        var app = new JdbcTemplate(appDataSource);
        assertThat(app.queryForObject("SELECT current_user", String.class)).isEqualTo(APP_RUNTIME);
        assertThat(applicationJdbc.getJdbcTemplate().queryForObject("SELECT current_user", String.class))
                .isEqualTo(APP_RUNTIME);
        assertThat(analytics.getJdbcTemplate().queryForObject("SELECT current_user", String.class))
                .isEqualTo(ANALYTICS_READER);
        var readOnly = new TransactionTemplate(analyticsTransactions);
        readOnly.setReadOnly(true);
        String transactionMode = readOnly.execute(status -> analytics.getJdbcTemplate()
                .queryForObject("SHOW transaction_read_only", String.class));
        assertThat(transactionMode).isEqualTo("on");
        assertThat(app.queryForList("""
                SELECT tablename FROM pg_tables WHERE schemaname = 'app'
                """, String.class)).containsExactlyInAnyOrder(
                "users", "refresh_tokens", "conversations", "messages", "query_history", "audit_events", "login_rate_limits");

        UUID userId = UUID.randomUUID();
        app.update("INSERT INTO app.users (id, email, password_hash) VALUES (?, ?, ?)",
                userId, userId + "@example.invalid", "synthetic-hash");
        assertThat(app.update("UPDATE app.users SET enabled = false WHERE id = ?", userId)).isEqualTo(1);
        assertThat(app.queryForObject("SELECT enabled FROM app.users WHERE id = ?", Boolean.class, userId))
                .isFalse();
        assertThat(app.update("DELETE FROM app.users WHERE id = ?", userId)).isEqualTo(1);
    }

    @Test
    void analyticsReaderCanOnlyReadApprovedBusinessViews() throws SQLException {
        try (var connection = DriverManager.getConnection(url("analytics"), ANALYTICS_READER, ANALYTICS_PASSWORD);
             var sql = connection.createStatement()) {
            try (var result = sql.executeQuery("SHOW default_transaction_read_only")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("on");
            }
            // Prove object grants deny writes independently of the session's read-only default.
            sql.execute("SET default_transaction_read_only = off");
            for (String view : new String[]{"customers", "categories", "products", "orders", "order_items"}) {
                try (var result = sql.executeQuery("SELECT count(*) FROM analytics." + view)) {
                    assertThat(result.next()).isTrue();
                }
            }
            for (String prohibited : new String[]{
                    "INSERT INTO analytics.customers VALUES (1, 'x', 'x', 'x')",
                    "UPDATE analytics.customers SET name = 'x'",
                    "DELETE FROM analytics.customers",
                    "SELECT * FROM ecommerce.customers",
                    "SELECT * FROM ecommerce.payments",
                    "SELECT * FROM ecommerce.returns",
                    "CREATE TEMP TABLE denied (id int)",
                    "CREATE TABLE analytics.denied (id int)",
                    "SELECT pg_catalog.lo_create(0)",
                    "SET ROLE querysense_analytics_owner"}) {
                assertThatExceptionOfType(SQLException.class).as(prohibited)
                        .isThrownBy(() -> sql.execute(prohibited))
                        .satisfies(error -> assertThat(error.getSQLState()).isEqualTo("42501"));
            }
            assertThatExceptionOfType(SQLException.class)
                    .isThrownBy(() -> sql.execute("SELECT email FROM analytics.customers"))
                    .satisfies(error -> assertThat(error.getSQLState()).isEqualTo("42703"));
        }
        assertConnectionDenied(url("app"), ANALYTICS_READER, ANALYTICS_PASSWORD);
        assertConnectionDenied(url("analytics"), APP_RUNTIME, APP_PASSWORD);
        assertConnectionDenied(POSTGRES.getJdbcUrl(), ANALYTICS_READER, ANALYTICS_PASSWORD);
    }

    @Test
    void bootstrapRejectsAnExistingReaderWithOwnerMembership() throws Exception {
        adminSql("GRANT querysense_analytics_owner TO querysense_analytics_reader");
        try {
            var result = executeBootstrap();
            assertThat(result.getExitCode()).isNotZero();
            assertThat(result.getStderr()).contains("unexpected role attributes or memberships");
        } finally {
            adminSql("REVOKE querysense_analytics_owner FROM querysense_analytics_reader");
        }
        bootstrap();
    }

    @Test
    void fixturesAreRepeatableAndFinanciallyConsistent(
            @Autowired @Qualifier("analyticsJdbcTemplate") NamedParameterJdbcTemplate analytics) throws Exception {
        var owner = ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        var generator = new SyntheticDataGenerator(owner.getDataSource());
        var small = new Settings(42, 12, 3, 10, 20, ANCHOR);
        generator.generate(small);
        assertFixture(owner, 12, 3, 10, 20);
        var revenue = analytics.getJdbcTemplate().queryForObject("""
                SELECT sum(total_amount) FROM analytics.orders WHERE status = 'COMPLETED'
                """, BigDecimal.class);
        assertThat(revenue).isEqualByComparingTo("11375.4");
        String first = fingerprint(owner);
        assertThatThrownBy(() -> generator.generate(small)).isInstanceOf(IllegalStateException.class);
        resetFixture(owner);
        owner.execute("ALTER TABLE ecommerce.returns ADD CONSTRAINT test_reject_fixture CHECK (quantity > 1)");
        try {
            assertThatThrownBy(() -> generator.generate(small)).isInstanceOf(DataAccessException.class)
                    .rootCause().hasMessageContaining("test_reject_fixture");
            for (String table : new String[]{"customers", "categories", "products", "orders",
                    "order_items", "payments", "returns"}) {
                assertThat(count(owner, table)).as(table).isZero();
            }
        } finally {
            owner.execute("ALTER TABLE ecommerce.returns DROP CONSTRAINT test_reject_fixture");
        }
        Callable<Boolean> seed = () -> {
            try {
                generator.generate(small);
                return true;
            } catch (IllegalStateException alreadySeeded) {
                assertThat(alreadySeeded).hasMessageContaining("requires an empty analytics database");
                return false;
            }
        };
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = executor.submit(seed);
            var right = executor.submit(seed);
            assertThat(java.util.List.of(left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(fingerprint(owner)).isEqualTo(first);
        resetFixture(owner);
        generator.generate(new Settings(43, 10_000, 20, 1_000, 100_000, ANCHOR));
        assertFixture(owner, 10_000, 20, 1_000, 100_000);
        assertThat(count(owner, "order_items")).isEqualTo(300_000);
    }

    private static void assertFixture(JdbcTemplate owner, int customers, int categories, int products, int orders) {
        assertThat(count(owner, "customers")).isEqualTo(customers);
        assertThat(count(owner, "categories")).isEqualTo(categories);
        assertThat(count(owner, "products")).isEqualTo(products);
        assertThat(count(owner, "orders")).isEqualTo(orders);
        assertThat(count(owner, "payments")).isEqualTo(orders);
        assertThat(count(owner, "returns")).isPositive();
        assertThat(owner.queryForObject("""
                SELECT count(*) FROM ecommerce.orders o
                LEFT JOIN (SELECT order_id, sum(quantity * unit_price) AS total
                           FROM ecommerce.order_items GROUP BY order_id) i USING (order_id)
                LEFT JOIN ecommerce.payments p USING (order_id)
                WHERE o.total_amount IS DISTINCT FROM i.total
                   OR o.total_amount IS DISTINCT FROM p.amount
                   OR p.status IS DISTINCT FROM CASE o.status
                        WHEN 'COMPLETED' THEN 'PAID' WHEN 'PENDING' THEN 'PENDING' ELSE 'FAILED' END
                   OR (p.paid_at IS NOT NULL AND p.paid_at < o.order_date)
                """, Long.class)).isZero();
        assertThat(owner.queryForObject("""
                SELECT count(*) FROM ecommerce.returns r
                JOIN ecommerce.order_items i USING (item_id)
                JOIN ecommerce.orders o USING (order_id)
                WHERE r.quantity > i.quantity OR o.status <> 'COMPLETED'
                   OR r.returned_at < o.order_date
                   OR r.refund_amount <> CASE r.status WHEN 'APPROVED' THEN r.quantity * i.unit_price ELSE 0 END
                """, Long.class)).isZero();
    }

    private static String fingerprint(JdbcTemplate owner) {
        return owner.queryForObject("""
                SELECT md5(string_agg(to_jsonb(o)::text, '|' ORDER BY order_id))
                FROM ecommerce.orders o
                """, String.class);
    }

    private static long count(JdbcTemplate owner, String table) {
        return owner.queryForObject("SELECT count(*) FROM ecommerce." + table, Long.class);
    }

    private static void resetFixture(JdbcTemplate owner) {
        owner.execute("""
                TRUNCATE ecommerce.returns, ecommerce.payments, ecommerce.order_items,
                    ecommerce.orders, ecommerce.products, ecommerce.categories, ecommerce.customers
                """);
    }

    private static void assertConnectionDenied(String url, String username, String password) {
        assertThatExceptionOfType(SQLException.class).isThrownBy(() -> {
            try (var ignored = DriverManager.getConnection(url, username, password)) {
                throw new AssertionError("Unexpected database access");
            }
        }).satisfies(error -> assertThat(error.getSQLState()).isEqualTo("42501"));
    }

    private static JdbcTemplate ownerJdbc(String database, String username, String password) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), username, password));
    }

    private static void bootstrap() throws Exception {
        var result = executeBootstrap();
        assertThat(result.getExitCode()).withFailMessage("PostgreSQL bootstrap failed").isZero();
    }

    private static org.testcontainers.containers.Container.ExecResult executeBootstrap() throws Exception {
        return POSTGRES.execInContainer("psql", "-X", "-U", POSTGRES.getUsername(),
                "-d", POSTGRES.getDatabaseName(), "-f", "/tmp/bootstrap.sql");
    }

    private static void adminSql(String statement) throws Exception {
        var result = POSTGRES.execInContainer("psql", "-X", "-v", "ON_ERROR_STOP=1",
                "-U", POSTGRES.getUsername(), "-d", POSTGRES.getDatabaseName(), "-c", statement);
        assertThat(result.getExitCode()).isZero();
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

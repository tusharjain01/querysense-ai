package com.querysense.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.querysense.analytics.execution.QueryResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Deterministic CI verification of the 200-case evaluation dataset and harness
 * against Testcontainers PostgreSQL and MockLlmGateway (liveModelMeasured = false).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "querysense.llm.max-attempts=1",
        "querysense.auth.secure-cookies=false",
        "querysense.http.cors.allowed-origins=http://127.0.0.1:5188",
        "querysense.http.cors.allow-credentials=true"
})
@org.springframework.context.annotation.Import(EvaluationPipelines.class)
@ActiveProfiles("test")
@Testcontainers
class EvaluationPipelineIT {
    private static final String APP_OWNER = "querysense_app_owner";
    private static final String APP_RUNTIME = "querysense_app_runtime";
    private static final String ANALYTICS_OWNER = "querysense_analytics_owner";
    private static final String ANALYTICS_READER = "querysense_analytics_reader";
    private static final String APP_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_PASSWORD = UUID.randomUUID().toString();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withDatabaseName("postgres")
            .withUsername("postgres")
            .withPassword(UUID.randomUUID().toString())
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("..", "infra", "postgres", "bootstrap.sql").toAbsolutePath()),
                    "/tmp/bootstrap.sql")
            .withEnv("APP_MIGRATION_PASSWORD", APP_OWNER_PASSWORD)
            .withEnv("APP_DB_PASSWORD", APP_PASSWORD)
            .withEnv("ANALYTICS_MIGRATION_PASSWORD", ANALYTICS_OWNER_PASSWORD)
            .withEnv("ANALYTICS_DB_PASSWORD", ANALYTICS_PASSWORD);

    @Container
    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerDatabases(DynamicPropertyRegistry registry) throws Exception {
        registry.add("querysense.llm.provider", () -> Boolean.getBoolean("evaluation.live") ? "gemini" : "mock");
        bootstrap();
        loadSchema(ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD),
                "app/V1__application_tables.sql", "app/V2__login_rate_limits.sql",
                "app/V3__conversation_idempotency.sql",
                "app/V4__audit_retention_and_history_indexes.sql");
        var analyticsOwner = ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        loadSchema(analyticsOwner, "analytics/V1__analytics_tables_and_views.sql");
        analyticsOwner.execute("""
                INSERT INTO ecommerce.categories (category_id, name, created_at) VALUES
                (1, 'Electronics', '2026-01-01T00:00:00Z'), (2, 'Books', '2026-01-01T00:00:00Z');
                INSERT INTO ecommerce.customers (customer_id, name, email, city, state, created_at) VALUES
                (1, 'Alice', 'alice@example.invalid', 'Mumbai', 'MH', '2026-01-01T00:00:00Z'),
                (2, 'Bob', 'bob@example.invalid', 'Delhi', 'DL', '2026-01-01T00:00:00Z');
                INSERT INTO ecommerce.products (product_id, category_id, name, price, cost_price, created_at) VALUES
                (1, 1, 'Phone', 1000.00, 700, '2026-01-01T00:00:00Z'), (2, 2, 'Novel', 500.00, 300, '2026-01-01T00:00:00Z');
                INSERT INTO ecommerce.orders (order_id, customer_id, order_date, status, total_amount) VALUES
                (1, 1, '2026-11-15T10:00:00Z', 'COMPLETED', 2000.00),
                (2, 2, '2026-11-20T10:00:00Z', 'COMPLETED', 500.00),
                (3, 1, '2026-11-21T10:00:00Z', 'CANCELLED', 900.00);
                INSERT INTO ecommerce.order_items (item_id, order_id, product_id, quantity, unit_price, unit_cost) VALUES
                (1, 1, 1, 2, 1000.00, 700.00),
                (2, 2, 2, 1, 500.00, 300.00),
                (3, 3, 1, 1, 900.00, 600.00);
                """);

        properties(registry, "app", APP_RUNTIME, APP_PASSWORD, APP_OWNER, APP_OWNER_PASSWORD);
        properties(registry, "analytics", ANALYTICS_READER, ANALYTICS_PASSWORD,
                ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    @Qualifier("analyticsJdbcTemplate")
    private NamedParameterJdbcTemplate analyticsJdbc;

    @Autowired
    private EvaluationPipelines pipelines;


    @Autowired
    private ObjectMapper mapper;

    @Test
    void allSupportedReferenceQueriesExecuteAndHarnessGeneratesMockReport() throws Exception {
        var cases = EvaluationCase.loadJsonl(Path.of("../evaluation/datasets/benchmark-200.jsonl"), mapper);
        assertThat(cases).hasSize(200);

        for (EvaluationCase c : cases) {
            if (c.expectedSupported()) {
                reference(c);
            }
        }
        var live = Boolean.getBoolean("evaluation.live");
        String mode = live ? "live-gemini" : "deterministic-mock";
        Path output = Path.of(System.getProperty("evaluation.output", "../evaluation/results"));
        String checkpointName = mode + "-" + java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(
                        (mode + System.getenv("LLM_MODEL") + Files.readString(Path.of("../evaluation/datasets/benchmark-200.jsonl")))
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8))).substring(0, 16);
        Path checkpoint = output.resolve(checkpointName + ".checkpoint.jsonl");
        if (!live) {
            Files.deleteIfExists(checkpoint);
        }
        var config = new EvaluationHarness.Config(mode, live, Duration.ZERO, 400, checkpoint,
                output.resolve(mode + "-benchmark-report.json"), output.resolve(mode + "-benchmark-report.csv"));
        var report = new EvaluationHarness(mapper).run(cases,
                c -> pipelines.evaluate(c, false, reference(c)),
                c -> pipelines.evaluate(c, true, reference(c)), config);
        assertThat(report.totalDatasetCases()).isEqualTo(200);
        if (!live) {
            assertThat(report.baseline().evaluatedCases()).isEqualTo(200);
            assertThat(report.enhanced().evaluatedCases()).isEqualTo(200);
            assertThat(report.baseline().correctSupportedCases()).isPositive();
            assertThat(report.enhanced().correctSupportedCases()).isPositive();
            Files.deleteIfExists(checkpoint);
        }
    }

    @org.springframework.boot.test.web.server.LocalServerPort
    private int port;

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "evaluation.browser", matches = "true")
    void browserExercisesRealBackendWithMockGateway() throws Exception {
        var browser = new ProcessBuilder("npm", "run", "test:e2e", "--", "backend.spec.ts")
                .directory(Path.of("../frontend").toFile())
                .redirectErrorStream(true).redirectOutput(Path.of("target", "playwright-backend.log").toFile());
        browser.environment().put("E2E_BACKEND_URL", "http://127.0.0.1:" + port);
        var process = browser.start();
        try {
            assertThat(process.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).as("See target/playwright-backend.log").isZero();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private QueryResult reference(EvaluationCase c) {
        if (!c.expectedSupported()) {
            return null;
        }
        return analyticsJdbc.getJdbcOperations().query(c.referenceSql(), rows -> {
            var columns = new java.util.ArrayList<QueryResult.ColumnMeta>();
            var data = new java.util.ArrayList<List<Object>>();
            var metadata = rows.getMetaData();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                columns.add(new QueryResult.ColumnMeta(metadata.getColumnLabel(i), switch (metadata.getColumnType(i)) {
                    case java.sql.Types.NUMERIC, java.sql.Types.DECIMAL, java.sql.Types.DOUBLE,
                            java.sql.Types.REAL, java.sql.Types.FLOAT -> QueryResult.ColumnType.DECIMAL;
                    case java.sql.Types.INTEGER, java.sql.Types.BIGINT, java.sql.Types.SMALLINT -> QueryResult.ColumnType.INTEGER;
                    case java.sql.Types.BOOLEAN -> QueryResult.ColumnType.BOOLEAN;
                    case java.sql.Types.DATE -> QueryResult.ColumnType.DATE;
                    case java.sql.Types.TIMESTAMP, java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> QueryResult.ColumnType.TIMESTAMP;
                    default -> QueryResult.ColumnType.STRING;
                }));
            }
            while (rows.next()) {
                var cells = new java.util.ArrayList<Object>();
                for (int i = 1; i <= columns.size(); i++) {
                    Object value = rows.getObject(i);
                    if (value instanceof java.sql.Timestamp timestamp) {
                        value = timestamp.toInstant().toString();
                    } else if (value instanceof java.time.OffsetDateTime timestamp) {
                        value = timestamp.toInstant().toString();
                    }
                    cells.add(value);
                }
                data.add(cells);
            }
            return new QueryResult(columns, data, data.size(), false, 0);
        });
    }

    private static void bootstrap() throws Exception {
        var result = POSTGRES.execInContainer("psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", POSTGRES.getUsername(),
                "-d", POSTGRES.getDatabaseName(), "-f", "/tmp/bootstrap.sql");
        assertThat(result.getExitCode()).isZero();
    }

    private static void loadSchema(JdbcTemplate jdbc, String... paths) {
        var populator = new ResourceDatabasePopulator();
        for (String p : paths) {
            populator.addScript(new ClassPathResource("db/migration/" + p));
        }
        populator.execute(jdbc.getDataSource());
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

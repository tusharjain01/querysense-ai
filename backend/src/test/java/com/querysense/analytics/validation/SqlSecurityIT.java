package com.querysense.analytics.validation;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@Testcontainers
class SqlSecurityIT {
    private static final String APP_OWNER = "querysense_app_owner";
    private static final String APP_RUNTIME = "querysense_app_runtime";
    private static final String ANALYTICS_OWNER = "querysense_analytics_owner";
    private static final String ANALYTICS_READER = "querysense_analytics_reader";
    private static final String APP_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_OWNER_PASSWORD = UUID.randomUUID().toString();
    private static final String ANALYTICS_PASSWORD = UUID.randomUUID().toString();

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
        var result = POSTGRES.execInContainer("psql", "-X", "-U", POSTGRES.getUsername(),
                "-d", POSTGRES.getDatabaseName(), "-f", "/tmp/bootstrap.sql");
        assertThat(result.getExitCode()).isZero();

        loadSchema(ownerJdbc("app", APP_OWNER, APP_OWNER_PASSWORD),
                "app/V1__application_tables.sql", "app/V2__login_rate_limits.sql",
                "app/V3__conversation_idempotency.sql",
                "app/V4__audit_retention_and_history_indexes.sql");
        loadSchema(ownerJdbc("analytics", ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD),
                "analytics/V1__analytics_tables_and_views.sql");

        properties(registry, "app", APP_RUNTIME, APP_PASSWORD, APP_OWNER, APP_OWNER_PASSWORD);
        properties(registry, "analytics", ANALYTICS_READER, ANALYTICS_PASSWORD,
                ANALYTICS_OWNER, ANALYTICS_OWNER_PASSWORD);
    }

    @Autowired
    @Qualifier("analyticsJdbcTemplate")
    private NamedParameterJdbcTemplate analyticsJdbc;

    @Autowired
    private SqlValidationService sqlValidation;

    @Test
    void astValidatorRejectsPolicyBypassAndInjectionAttempts() {
        var intent = new com.querysense.analytics.intent.QueryIntent(
                com.querysense.analytics.intent.QueryOperation.LIST,
                "orders",
                null,
                java.util.List.of(),
                java.util.List.of(),
                null,
                null,
                null,
                10);
        var limitParam = java.util.List.of(new com.querysense.analytics.generation.QueryParameter(
                "limit", com.querysense.analytics.generation.QueryParameter.ParameterType.INTEGER, 10));

        for (String unsafeSql : java.util.List.of(
                "SELECT * FROM analytics.orders LIMIT :limit",
                "SELECT analytics.orders.order_id FROM analytics.orders; DROP TABLE app.users",
                "WITH cte AS (SELECT order_id FROM analytics.orders) SELECT order_id FROM cte LIMIT :limit",
                "SELECT analytics.orders.order_id FROM analytics.orders WHERE order_id IN (SELECT order_id FROM analytics.orders) LIMIT :limit",
                "SELECT analytics.orders.order_id FROM analytics.orders UNION SELECT customer_id FROM analytics.customers LIMIT :limit",
                "SELECT table_name FROM information_schema.tables LIMIT :limit",
                "SELECT rolname FROM pg_catalog.pg_roles LIMIT :limit",
                "SELECT id FROM app.users LIMIT :limit",
                "SELECT order_id FROM ecommerce.orders LIMIT :limit",
                "SELECT pg_sleep(5) FROM analytics.orders LIMIT :limit",
                "SELECT analytics.orders.order_id FROM analytics.orders WHERE analytics.orders.status = 'COMPLETED' LIMIT :limit",
                "SELECT analytics.orders.order_id FROM analytics.orders -- comment\nLIMIT :limit"
        )) {
            var generated = new com.querysense.analytics.generation.GeneratedQuery(
                    unsafeSql, limitParam, java.util.List.of(), intent);
            assertThatExceptionOfType(com.querysense.common.web.ApiException.class)
                    .as(unsafeSql)
                    .isThrownBy(() -> sqlValidation.validate(generated));
        }
    }

    @Test
    void databaseRoleBlocksUnsafeOperationsEvenWithoutAppValidation() throws SQLException {
        // Verify role has no inherited privileges, no superuser, and 5s statement timeout.
        var roleInfo = analyticsJdbc.getJdbcOperations().queryForMap("""
                SELECT rolinherit, rolsuper, rolcreatedb, rolcreaterole
                FROM pg_catalog.pg_roles WHERE rolname = 'querysense_analytics_reader'
                """);
        assertThat(roleInfo.get("rolinherit")).isEqualTo(false);
        assertThat(roleInfo.get("rolsuper")).isEqualTo(false);
        assertThat(roleInfo.get("rolcreatedb")).isEqualTo(false);
        assertThat(roleInfo.get("rolcreaterole")).isEqualTo(false);

        assertThat(analyticsJdbc.getJdbcOperations().queryForObject(
                "SHOW statement_timeout", String.class)).isEqualTo("5s");
        assertThat(analyticsJdbc.getJdbcOperations().queryForObject(
                "SHOW lock_timeout", String.class)).isEqualTo("1s");
        assertThat(analyticsJdbc.getJdbcOperations().queryForObject(
                "SHOW default_transaction_read_only", String.class)).isEqualTo("on");

        // Unsafe operations executed directly against analyticsJdbcTemplate must fail at DB layer.
        for (String unsafe : new String[]{
                "INSERT INTO analytics.orders (order_id, customer_id, order_date, status, total_amount) VALUES (1, 1, now(), 'COMPLETED', 10)",
                "UPDATE analytics.orders SET status = 'CANCELLED'",
                "DELETE FROM analytics.orders",
                "DROP VIEW analytics.orders",
                "CREATE TABLE analytics.evil (id int)",
                "SELECT * FROM ecommerce.orders",
                "SELECT * FROM ecommerce.payments",
                "SELECT * FROM ecommerce.returns",
                "SELECT email FROM analytics.customers",
                "SELECT pg_catalog.lo_create(0)",
                "SELECT pg_catalog.lo_creat(0)",
                "SELECT pg_catalog.pg_read_file('/etc/passwd')",
                "SET ROLE querysense_analytics_owner"
        }) {
            assertThatExceptionOfType(DataAccessException.class).as(unsafe)
                    .isThrownBy(() -> analyticsJdbc.getJdbcOperations().execute(unsafe));
        }

        // Verify statement timeout cancels long-running queries.
        try (var conn = DriverManager.getConnection(url("analytics"), ANALYTICS_READER, ANALYTICS_PASSWORD);
             var stmt = conn.createStatement()) {
            assertThatExceptionOfType(SQLException.class)
                    .isThrownBy(() -> stmt.execute("SELECT pg_sleep(6)"))
                    .satisfies(ex -> assertThat(ex.getSQLState()).isEqualTo("57014"));
        }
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

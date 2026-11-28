package com.querysense.analytics.fixture;

import java.time.LocalDate;
import javax.sql.DataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class SyntheticDataGenerator {
    public record Settings(int seed, int customers, int categories, int products,
                           int orders, LocalDate anchorDate) {
        public Settings {
            if (customers < 1 || categories < 1 || products < 1 || orders < 1
                    || customers > 1_000_000 || categories > 10_000
                    || products > 100_000 || orders > 1_000_000 || anchorDate == null) {
                throw new IllegalArgumentException("Invalid synthetic dataset settings");
            }
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public SyntheticDataGenerator(DataSource ownerDataSource) {
        jdbc = new JdbcTemplate(ownerDataSource);
        transaction = new TransactionTemplate(new JdbcTransactionManager(ownerDataSource));
        // The emptiness check must see commits made while waiting for the advisory lock.
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public void generate(Settings settings) {
        transaction.executeWithoutResult(status -> {
            // Serialize concurrent seed runs on the same analytics database.
            jdbc.execute("SELECT pg_advisory_xact_lock(726039835413)");
            Boolean populated = jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM ecommerce.customers)
                        OR EXISTS (SELECT 1 FROM ecommerce.categories)
                        OR EXISTS (SELECT 1 FROM ecommerce.products)
                        OR EXISTS (SELECT 1 FROM ecommerce.orders)
                    """, Boolean.class);
            if (Boolean.TRUE.equals(populated)) {
                throw new IllegalStateException("Synthetic seeding requires an empty analytics database");
            }
            set("seed", settings.seed());
            set("customers", settings.customers());
            set("categories", settings.categories());
            set("products", settings.products());
            set("orders", settings.orders());
            set("anchor", settings.anchorDate());
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/fixtures/synthetic.sql"));
                return null;
            });
        });
    }

    private void set(String name, Object value) {
        jdbc.queryForObject("SELECT set_config(?, ?, true)", String.class,
                "querysense.fixture_" + name, value.toString());
    }
}

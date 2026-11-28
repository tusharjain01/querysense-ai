package com.querysense.health;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("!smoke")
class DatabaseHealthConfiguration {
    @Bean
    HealthIndicator appDatabaseHealthIndicator(@Qualifier("appDataSource") DataSource dataSource,
                                              @Value("${querysense.health.database-query-timeout-seconds}") int timeout) {
        return databaseHealth(dataSource, "SELECT id FROM app.users WHERE false", timeout);
    }

    @Bean
    HealthIndicator analyticsDatabaseHealthIndicator(@Qualifier("analyticsDataSource") DataSource dataSource,
                                                    @Value("${querysense.health.database-query-timeout-seconds}") int timeout) {
        return databaseHealth(dataSource, "SELECT order_id FROM analytics.orders WHERE false", timeout);
    }

    private HealthIndicator databaseHealth(DataSource dataSource, String probe, int timeout) {
        if (timeout < 1) {
            throw new IllegalArgumentException("Database health query timeout must be at least one second");
        }
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(timeout);
        return () -> {
            try {
                jdbc.execute(probe);
                return Health.up().build();
            } catch (DataAccessException exception) {
                return Health.down().build();
            }
        };
    }
}

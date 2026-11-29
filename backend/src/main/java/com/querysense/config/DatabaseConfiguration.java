package com.querysense.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;

@Configuration(proxyBeanMethods = false)
@Profile("!smoke")
@EnableConfigurationProperties(DatabaseProperties.class)
class DatabaseConfiguration {
    @Bean(destroyMethod = "close")
    @Primary
    HikariDataSource appDataSource(DatabaseProperties properties) {
        return pool(properties.app(), "querysense-app", false);
    }

    @Bean(destroyMethod = "close")
    HikariDataSource analyticsDataSource(DatabaseProperties properties) {
        return pool(properties.analytics(), "querysense-analytics", true);
    }

    @Bean
    @Primary
    JpaTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    @Bean(defaultCandidate = false)
    NamedParameterJdbcTemplate analyticsJdbcTemplate(
            @Qualifier("analyticsDataSource") DataSource dataSource,
            @org.springframework.beans.factory.annotation.Value("${querysense.analytics.query-timeout-seconds:5}") int queryTimeoutSeconds,
            @org.springframework.beans.factory.annotation.Value("${querysense.analytics.max-rows:101}") int maxRows) {
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(queryTimeoutSeconds);
        jdbc.setMaxRows(maxRows);
        return new NamedParameterJdbcTemplate(jdbc);
    }

    @Bean
    JdbcTransactionManager analyticsTransactionManager(
            @Qualifier("analyticsDataSource") DataSource dataSource) {
        var manager = new JdbcTransactionManager(dataSource);
        manager.setEnforceReadOnly(true);
        return manager;
    }

    private HikariDataSource pool(DatabaseProperties.Database database, String name, boolean readOnly) {
        var config = new HikariConfig();
        config.setPoolName(name);
        config.setJdbcUrl(database.url());
        config.setUsername(database.username());
        config.setPassword(database.password());
        config.setMaximumPoolSize(database.maximumPoolSize());
        config.setConnectionTimeout(database.connectionTimeout().toMillis());
        config.setReadOnly(readOnly);
        return new HikariDataSource(config);
    }
}

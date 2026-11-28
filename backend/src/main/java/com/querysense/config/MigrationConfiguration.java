package com.querysense.config;

import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!smoke")
@ConditionalOnProperty(name = "querysense.database.migrate", havingValue = "true", matchIfMissing = true)
class MigrationConfiguration {
    @Bean
    FlywayMigrationInitializer appMigration(DatabaseProperties properties) {
        return migrate(properties.app(), "app");
    }

    @Bean
    FlywayMigrationInitializer analyticsMigration(DatabaseProperties properties) {
        return migrate(properties.analytics(), "analytics");
    }

    private FlywayMigrationInitializer migrate(DatabaseProperties.Database database, String location) {
        database.requireMigrationCredentials();
        Flyway flyway = Flyway.configure()
                .dataSource(database.url(), database.migrationUsername(), database.migrationPassword())
                .defaultSchema("flyway")
                .locations("classpath:db/migration/" + location)
                .cleanDisabled(true)
                .load();
        return new FlywayMigrationInitializer(flyway);
    }
}

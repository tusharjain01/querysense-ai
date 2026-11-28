package com.querysense.analytics.fixture;

import com.querysense.config.DatabaseProperties;
import java.time.LocalDate;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration(proxyBeanMethods = false)
@Profile("seed")
class SeedConfiguration {
    @Bean
    ApplicationRunner runSyntheticSeed(DatabaseProperties databaseProperties, Environment environment) {
        return args -> {
            if (environment.acceptsProfiles(Profiles.of("prod"))) {
                throw new IllegalStateException("Synthetic seeding is disabled in the prod profile");
            }
            var analytics = databaseProperties.analytics();
            analytics.requireMigrationCredentials();
            var ownerDataSource = new DriverManagerDataSource(
                    analytics.url(), analytics.migrationUsername(), analytics.migrationPassword());
            String size = environment.getProperty("querysense.seed.size", "small");
            boolean demo = switch (size) {
                case "small" -> false;
                case "demo" -> true;
                default -> throw new IllegalArgumentException("Synthetic seed size must be small or demo");
            };
            var settings = new SyntheticDataGenerator.Settings(
                    environment.getProperty("querysense.seed.value", Integer.class, 42),
                    environment.getProperty("querysense.seed.customers", Integer.class, demo ? 10_000 : 12),
                    environment.getProperty("querysense.seed.categories", Integer.class, demo ? 20 : 3),
                    environment.getProperty("querysense.seed.products", Integer.class, demo ? 1_000 : 10),
                    environment.getProperty("querysense.seed.orders", Integer.class, demo ? 100_000 : 20),
                    LocalDate.parse(environment.getProperty("querysense.seed.anchor", "2026-01-01")));
            new SyntheticDataGenerator(ownerDataSource).generate(settings);
        };
    }
}

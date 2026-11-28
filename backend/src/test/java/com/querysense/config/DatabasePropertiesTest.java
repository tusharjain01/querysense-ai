package com.querysense.config;

import java.time.Duration;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DatabasePropertiesTest {
    @Test
    void bindsBothJdbcUrlsFromTheNeonConnectionWithoutReusingAdministratorCredentials() {
        var values = new HashMap<String, String>();
        values.put("querysense.database.neon-url",
                "postgresql://administrator:synthetic-secret@ep-example.neon.tech/neondb?sslmode=require");
        for (String database : new String[] {"app", "analytics"}) {
            String prefix = "querysense.database." + database + ".";
            values.put(prefix + "username", "runtime");
            values.put(prefix + "password", "runtime-password");
            values.put(prefix + "migration-username", "owner");
            values.put(prefix + "maximum-pool-size", "5");
            values.put(prefix + "connection-timeout", "30s");
        }

        var settings = new Binder(new MapConfigurationPropertySource(values))
                .bind("querysense.database", DatabaseProperties.class).get();

        assertThat(settings.app().url()).startsWith("jdbc:postgresql://ep-example.neon.tech/querysense_app?")
                .contains("sslmode=verify-full", "channelBinding=require")
                .doesNotContain("administrator", "synthetic-secret");
        assertThat(settings.analytics().url()).contains("/querysense_analytics?");
        assertThat(settings.app().username()).isEqualTo("runtime");
        assertThat(settings.app().migrationUsername()).isEqualTo("owner");
    }

    @Test
    void rejectsOwnerAsRuntimeUserEvenWithoutMigrationPassword() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> database("owner", Duration.ofSeconds(30)))
                .withMessage("Runtime and migration database roles must differ");
    }

    @Test
    void runtimeSettingsDoNotRequireMigrationPassword() {
        assertThatCode(() -> database("runtime", Duration.ofSeconds(30)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsTimeoutBelowHikariMinimum() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> database("runtime", Duration.ofMillis(249)))
                .withMessageContaining("timeout of at least 250ms");
    }

    private static DatabaseProperties.Database database(String username, Duration timeout) {
        return new DatabaseProperties.Database(
                "jdbc:postgresql://localhost/querysense_app", username, "test-password",
                "owner", "", 5, timeout);
    }
}

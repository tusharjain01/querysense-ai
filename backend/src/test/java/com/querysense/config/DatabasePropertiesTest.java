package com.querysense.config;

import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DatabasePropertiesTest {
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

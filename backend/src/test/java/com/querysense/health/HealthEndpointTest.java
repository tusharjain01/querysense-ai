package com.querysense.health;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"test", "smoke"})
class HealthEndpointTest {
    @Autowired
    private TestRestTemplate client;

    @Test
    void exposesOnlyAggregateHealth() throws Exception {
        var response = client.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        org.skyscreamer.jsonassert.JSONAssert.assertEquals(
                "{\"status\":\"UP\"}", response.getBody(), true);
    }

    @Test
    void doesNotExposeEnvironment() {
        var response = client.getForEntity("/actuator/env", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}

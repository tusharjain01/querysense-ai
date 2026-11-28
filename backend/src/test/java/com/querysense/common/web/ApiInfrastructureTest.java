package com.querysense.common.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "springdoc.api-docs.enabled=true",
        "springdoc.swagger-ui.enabled=true",
        "querysense.http.cors.allowed-origins=https://frontend.example"
})
@AutoConfigureMockMvc
@WithMockUser
@ActiveProfiles({"test", "smoke"})
@Import(ApiInfrastructureTest.TestRoutes.class)
@ExtendWith(OutputCaptureExtension.class)
class ApiInfrastructureTest {
    private static final String CORRELATION_ID = "62fb369b-a52a-4d28-a553-f1bf78369a11";
    private static final String SECRET = "never-echo-sensitive-input";
    private static final String PATH = "/api/v1/test";
    private static final String ALLOWED_ORIGIN = "https://frontend.example";

    @Autowired
    private MockMvc mvc;

    @Test
    void validatesRequestBodyWithSanitizedFieldErrors() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + SECRET + "\"}")
                        .header(RequestCorrelationFilter.HEADER, CORRELATION_ID))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.traceId").value(CORRELATION_ID))
                .andExpect(header().string(RequestCorrelationFilter.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("name"))
                .andExpect(jsonPath("$.fieldErrors[0].message").value("Invalid value."))
                .andExpect(content().string(not(containsString(SECRET))));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void validatesRequestParametersAndMalformedJson() throws Exception {
        mvc.perform(get(PATH).param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("limit"));
        mvc.perform(get(PATH).param("limit", SECRET))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString(SECRET))));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"" + SECRET))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors").isEmpty())
                .andExpect(content().string(not(containsString(SECRET))));
    }

    @Test
    void mapsDomainAndDatabaseFailuresWithoutExposingTheirCauses() throws Exception {
        mvc.perform(get(PATH + "/failure/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_VERSION_CONFLICT"))
                .andExpect(content().string(not(containsString(SECRET))));
        mvc.perform(get(PATH + "/failure/database"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DATABASE_EXECUTION_FAILED"))
                .andExpect(content().string(not(containsString(SECRET))));
        mvc.perform(get(PATH + "/failure/timeout"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("QUERY_TIMEOUT"))
                .andExpect(content().string(not(containsString(SECRET))));
    }

    @Test
    void logsOnlySafeMetadataAndReplacesInvalidCorrelationIds(CapturedOutput output) throws Exception {
        var result = mvc.perform(get(PATH + "/failure/" + SECRET).queryParam("token", SECRET)
                        .header("X-Untrusted-Header", SECRET)
                        .header(RequestCorrelationFilter.HEADER, SECRET))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(not(containsString(SECRET))))
                .andReturn();
        String id = result.getResponse().getHeader(RequestCorrelationFilter.HEADER);
        assertThat(UUID.fromString(id).toString()).isEqualTo(id);
        assertThat(result.getResponse().getContentAsString()).contains(id);
        assertThat(MDC.get("traceId")).isNull();
        assertThat(output.getOut()).contains("\"message\":\"http.request\"", "\"route\":\"" + PATH + "/failure/{kind}\"",
                "\"method\":\"GET\"", "\"status\":500", "\"durationMs\":", "\"traceId\":\"" + id + "\"")
                .doesNotContain(SECRET);
    }

    @Test
    void preservesHttpSemanticsAndSanitizesServletErrors() throws Exception {
        mvc.perform(get(PATH + "/failure/annotated"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(content().string(not(containsString(SECRET))));
        mvc.perform(get("/api/v1/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(put(PATH))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN).content(SECRET))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        mvc.perform(get("/error").accept(MediaType.TEXT_HTML)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException(SECRET)))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString(SECRET))));
    }

    @Test
    void handlesAllowedAndRejectedCorsPreflights() throws Exception {
        mvc.perform(options(PATH).header("Origin", ALLOWED_ORIGIN)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,x-correlation-id"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ALLOWED_ORIGIN))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"))
                .andExpect(header().exists(RequestCorrelationFilter.HEADER));
        mvc.perform(get(PATH).header("Origin", ALLOWED_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Expose-Headers", containsString(RequestCorrelationFilter.HEADER)));
        mvc.perform(options(PATH).header("Origin", "https://denied.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header(RequestCorrelationFilter.HEADER, CORRELATION_ID))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(jsonPath("$.code").value("CORS_DENIED"))
                .andExpect(jsonPath("$.traceId").value(CORRELATION_ID));
    }

    @Test
    void generatesOpenApiForHealthAndOnlyImplementedRoutes() throws Exception {
        mvc.perform(get("/v3/api-docs").with(request -> {
                    request.setServerName("untrusted.example");
                    return request;
                }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("QuerySense AI API"))
                .andExpect(jsonPath("$.servers[0].url").value("/"))
                .andExpect(content().string(not(containsString("untrusted.example"))))
                .andExpect(jsonPath("$.paths['/actuator/health']").exists())
                .andExpect(jsonPath("$.components.schemas.ApiError.properties.traceId").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login']").doesNotExist())
                .andExpect(jsonPath("$.paths['/error']").doesNotExist());
    }

    @TestComponent
    @RestController
    static class TestRoutes {
        record Input(@NotBlank @Size(max = 12, message = SECRET) String name) {}

        @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
        void body(@Valid @RequestBody Input input) {}

        @GetMapping(PATH)
        void parameter(@RequestParam(name = "limit", defaultValue = "10") @Min(1) int pageSize) {}

        @GetMapping(PATH + "/failure/{kind}")
        void failure(@PathVariable String kind) {
            switch (kind) {
                case "annotated" -> throw new MissingFixtureException();
                case "conflict" -> throw new ApiException(ErrorCode.SESSION_VERSION_CONFLICT, new IllegalStateException(SECRET));
                case "database" -> throw new DataAccessResourceFailureException(SECRET);
                case "timeout" -> throw new QueryTimeoutException(SECRET);
                default -> throw new IllegalStateException(SECRET);
            }
        }
    }

    @ResponseStatus(code = HttpStatus.NOT_FOUND, reason = SECRET)
    static class MissingFixtureException extends RuntimeException {}
}

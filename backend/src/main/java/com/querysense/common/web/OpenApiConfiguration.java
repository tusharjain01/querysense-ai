package com.querysense.common.web;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class OpenApiConfiguration {
    @Bean
    OpenAPI querySenseApi(@Value("${server.servlet.context-path:}") String contextPath) {
        var components = new Components();
        components.addSecuritySchemes("bearerAuth", new SecurityScheme()
                .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"));
        components.addSecuritySchemes("csrfToken", new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.HEADER).name("X-XSRF-TOKEN")
                .description("Use the token from GET /api/v1/auth/csrf and retain its cookie."));
        ModelConverters.getInstance().read(ApiError.class).forEach(components::addSchemas);
        var server = new Server().url(contextPath.isEmpty() ? "/" : contextPath);
        return new OpenAPI().components(components).servers(List.of(server)).info(new Info()
                .title("QuerySense AI API")
                .version("v1")
                .description("""
                        Run GET /api/v1/auth/csrf, then register or sign in. This Swagger UI remembers the
                        CSRF token and access JWT for later same-origin requests. For conversation and query
                        path IDs, use 00000000-0000-0000-0000-000000000000 to reuse the last ID.
                        Use 2147483647 as expectedVersion to reuse the last version.
                        Explicit headers and values remain usable. Reload Swagger UI to clear workflow state.
                        """));
    }
}

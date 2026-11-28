package com.querysense.common.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(CorsConfiguration.Settings.class)
class CorsConfiguration {
    @ConfigurationProperties("querysense.http.cors")
    record Settings(List<String> allowedOrigins, boolean allowCredentials) {
        Settings {
            allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
            for (String origin : allowedOrigins) {
                URI uri = URI.create(origin);
                String scheme = uri.getScheme();
                if (scheme == null || !Set.of("http", "https").contains(scheme) || uri.getHost() == null
                        || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                        || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() > 65535) {
                    throw new IllegalArgumentException("CORS entries must be exact HTTP(S) origins");
                }
            }
        }
    }

    @Bean
    FilterRegistrationBean<CorsFilter> apiCors(Settings settings, ObjectMapper objectMapper) {
        var policy = new org.springframework.web.cors.CorsConfiguration();
        policy.setAllowedOrigins(settings.allowedOrigins());
        policy.setAllowedMethods(List.of("GET", "HEAD", "POST", "PATCH", "DELETE", "OPTIONS"));
        policy.setAllowedHeaders(List.of("Accept", "Authorization", "Content-Type", "X-XSRF-TOKEN", RequestCorrelationFilter.HEADER));
        policy.setExposedHeaders(List.of(RequestCorrelationFilter.HEADER, "Retry-After"));
        policy.setAllowCredentials(settings.allowCredentials());
        policy.setMaxAge(600L);

        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", policy);
        var filter = new CorsFilter(source);
        filter.setCorsProcessor(new DefaultCorsProcessor() {
            @Override
            protected void rejectRequest(ServerHttpResponse response) throws IOException {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                var error = ApiError.of(HttpStatus.FORBIDDEN.value(), ErrorCode.CORS_DENIED,
                        ((ServletServerHttpResponse) response).getServletResponse().getHeader(RequestCorrelationFilter.HEADER),
                        List.of());
                response.getBody().write(objectMapper.writeValueAsBytes(error));
                response.flush();
            }
        });
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/api/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }
}

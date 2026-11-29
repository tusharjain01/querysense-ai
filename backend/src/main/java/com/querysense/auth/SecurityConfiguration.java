package com.querysense.auth;

import com.querysense.common.web.ApiError;
import com.querysense.common.web.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(AuthSettings.class)
@EnableScheduling
class SecurityConfiguration {
    static final String AUTH_PATH = "/api/v1/auth";

    @Bean
    JwtDecoder jwtDecoder(JwtTokens jwtTokens) {
        return jwtTokens.decoder();
    }

    @Bean
    JwtTokens jwtTokens(AuthSettings settings, Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("prod")) && !settings.secureCookies()) {
            throw new IllegalArgumentException("Secure authentication cookies are required in production");
        }
        return new JwtTokens(settings);
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, JwtDecoder decoder, AuthSettings settings,
                                    ObjectMapper mapper, ServletContext servletContext) throws Exception {
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieName("querysense_csrf");
        csrf.setCookiePath(cookiePath(servletContext));
        csrf.setCookieCustomizer(cookie -> cookie.secure(settings.secureCookies())
                .httpOnly(true).sameSite("Strict"));
        return http
                .csrf(configurer -> configurer.csrfTokenRepository(csrf)
                        .csrfTokenRequestHandler(headerOnlyCsrf())
                        .requireCsrfProtectionMatcher(PathPatternRequestMatcher.withDefaults()
                                .matcher(HttpMethod.POST, AUTH_PATH + "/**")))
                .sessionManagement(configurer -> configurer.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(configurer -> configurer
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, AUTH_PATH + "/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, AUTH_PATH + "/register", AUTH_PATH + "/login",
                                AUTH_PATH + "/refresh", AUTH_PATH + "/logout").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/metrics", "/actuator/metrics/**", "/actuator/info",
                                "/actuator/prometheus", "/actuator/prometheus/**").authenticated()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .exceptionHandling(configurer -> configurer
                        .authenticationEntryPoint((request, response, exception) ->
                                unauthorized(mapper, request, response))
                        .accessDeniedHandler((request, response, exception) -> writeError(mapper, request, response,
                                exception instanceof CsrfException ? ErrorCode.CSRF_INVALID : ErrorCode.ACCESS_DENIED)))
                .oauth2ResourceServer(configurer -> configurer.jwt(jwt -> jwt.decoder(decoder))
                        .authenticationEntryPoint((request, response, exception) ->
                                unauthorized(mapper, request, response)))
                .build();
    }

    static String cookiePath(ServletContext context) {
        return context.getContextPath() + AUTH_PATH;
    }

    private static CsrfTokenRequestHandler headerOnlyCsrf() {
        var masked = new XorCsrfTokenRequestAttributeHandler();
        return new CsrfTokenRequestHandler() {
            @Override
            public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> token) {
                masked.handle(request, response, token);
            }

            @Override
            public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
                return request.getHeader(token.getHeaderName()) == null
                        ? null : masked.resolveCsrfTokenValue(request, token);
            }
        };
    }

    private static void unauthorized(ObjectMapper mapper, HttpServletRequest request,
                                     HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        writeError(mapper, request, response, ErrorCode.UNAUTHENTICATED);
    }

    private static void writeError(ObjectMapper mapper, HttpServletRequest request, HttpServletResponse response,
                                   ErrorCode code) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ApiError.forRequest(code, request));
    }
}

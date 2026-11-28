package com.querysense.auth;

import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!smoke")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping(SecurityConfiguration.AUTH_PATH)
@Tag(name = "Authentication")
class AuthController {
    static final String REFRESH_COOKIE = "querysense_refresh";
    private final AuthService auth;
    private final AuthSettings settings;
    private final LoginRateLimiter limiter;
    private final String cookiePath;

    AuthController(AuthService auth, AuthSettings settings, LoginRateLimiter limiter, ServletContext servletContext) {
        this.auth = auth;
        this.settings = settings;
        this.limiter = limiter;
        this.cookiePath = SecurityConfiguration.cookiePath(servletContext);
    }

    record Registration(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(min = 12, max = 72) String password) {
        @Override
        public String toString() { return "Registration[redacted]"; }
    }
    record Credentials(@NotBlank @Email @Size(max = 254) String email,
                       @NotBlank @Size(max = 72) String password) {
        @Override
        public String toString() { return "Credentials[redacted]"; }
    }
    record CsrfResponse(String token) {
        @Override
        public String toString() { return "CsrfResponse[redacted]"; }
    }

    @GetMapping("/csrf")
    @Operation(summary = "Get a CSRF token", description = "Retain the response cookie and send the JSON token in X-XSRF-TOKEN on authentication POST requests.")
    CsrfResponse csrf(CsrfToken csrfToken) {
        return new CsrfResponse(csrfToken.getToken());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a user", security = @SecurityRequirement(name = "csrfToken"))
    AuthService.UserProfile register(@Valid @RequestBody Registration input) {
        return auth.register(input.email(), input.password());
    }

    @PostMapping("/login")
    @Operation(summary = "Sign in", description = "Returns an access JWT and sets the refresh cookie.",
            security = @SecurityRequirement(name = "csrfToken"))
    AuthService.AccessSession login(@Valid @RequestBody Credentials input, HttpServletRequest request,
                                    HttpServletResponse response) {
        var retry = limiter.retryAfter(request.getRemoteAddr());
        if (retry.isPresent()) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retry.getAsLong()));
            throw new ApiException(ErrorCode.RATE_LIMIT_EXCEEDED);
        }
        return setSession(response, auth.login(input.email(), input.password()));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Refresh the session", description = "Sends and rotates the refresh cookie.",
            security = @SecurityRequirement(name = "csrfToken"))
    AuthService.AccessSession refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String token,
                                      HttpServletResponse response) {
        var session = auth.refresh(token);
        if (session.isEmpty()) {
            setCookie(response, "", Duration.ZERO);
            throw new ApiException(ErrorCode.UNAUTHENTICATED);
        }
        return setSession(response, session.get());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Sign out", description = "Revokes the refresh session and clears its cookie.",
            security = @SecurityRequirement(name = "csrfToken"))
    void logout(@CookieValue(name = REFRESH_COOKIE, required = false) String token, HttpServletResponse response) {
        auth.logout(token);
        setCookie(response, "", Duration.ZERO);
    }

    @GetMapping("/me")
    @Operation(summary = "Get the signed-in user", security = @SecurityRequirement(name = "bearerAuth"))
    AuthService.UserProfile currentUser(@AuthenticationPrincipal Jwt principal) {
        return auth.currentUser(UUID.fromString(principal.getSubject()));
    }

    private AuthService.AccessSession setSession(HttpServletResponse response, AuthService.Session session) {
        Duration remaining = Duration.between(Instant.now(), session.refreshExpiry());
        setCookie(response, session.refreshToken(), remaining.isNegative() ? Duration.ZERO : remaining);
        return session.access();
    }

    private void setCookie(HttpServletResponse response, String value, Duration maxAge) {
        var cookie = ResponseCookie.from(REFRESH_COOKIE, value).httpOnly(true)
                .secure(settings.secureCookies()).sameSite("Strict").path(cookiePath)
                .maxAge(maxAge).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}

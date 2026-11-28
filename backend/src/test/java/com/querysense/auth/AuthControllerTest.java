package com.querysense.auth;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AuthControllerTest {
    @Test
    void clearsRefreshCookieUnderTheConfiguredServletContext() {
        var context = new MockServletContext();
        context.setContextPath("/querysense");
        var settings = new AuthSettings("", "querysense", Duration.ofMinutes(5), Duration.ofDays(7),
                true, 8, Duration.ofMinutes(1));
        var controller = new AuthController(mock(AuthService.class), settings, mock(LoginRateLimiter.class), context);
        var response = new MockHttpServletResponse();

        controller.logout(null, response);

        assertThat(response.getHeader("Set-Cookie"))
                .contains("Path=/querysense/api/v1/auth", "Max-Age=0", "Secure", "HttpOnly");
        assertThat(SecurityConfiguration.cookiePath(context)).isEqualTo("/querysense/api/v1/auth");
    }
}

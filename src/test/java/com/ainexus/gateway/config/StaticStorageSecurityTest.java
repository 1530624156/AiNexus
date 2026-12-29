package com.ainexus.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class StaticStorageSecurityTest {
    @Test void hiddenAndTraversalStaticPathsAreRejectedWithNosniffForSafePath() throws Exception {
        var config = new WebConfig(mock(com.ainexus.gateway.auth.InternalAuthInterceptor.class), mock(com.ainexus.gateway.auth.AdminAuthInterceptor.class), mock(com.ainexus.gateway.auth.ConsoleAuthInterceptor.class), mock(com.ainexus.gateway.auth.AdminSessionInterceptor.class), new GatewayProperties());
        var registry = new org.springframework.web.servlet.config.annotation.InterceptorRegistry(); config.addInterceptors(registry);
        var field = org.springframework.web.servlet.config.annotation.InterceptorRegistry.class.getDeclaredField("registrations"); field.setAccessible(true);
        var registrations = (java.util.List<?>) field.get(registry);
        var registration = registrations.get(0); var interceptorField = registration.getClass().getDeclaredField("interceptor"); interceptorField.setAccessible(true);
        var interceptor = (org.springframework.web.servlet.HandlerInterceptor) interceptorField.get(registration);
        var safeRequest = new MockHttpServletRequest("GET", "/static/video.mp4"); var safeResponse = new MockHttpServletResponse();
        assertThat(interceptor.preHandle(safeRequest, safeResponse, new Object())).isTrue(); assertThat(safeResponse.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        var hidden = new MockHttpServletRequest("GET", "/static/.ainexus-annual-report.json"); assertThat(interceptor.preHandle(hidden, new MockHttpServletResponse(), new Object())).isFalse();
        var traversal = new MockHttpServletRequest("GET", "/static/%2e%2e/secret"); assertThat(interceptor.preHandle(traversal, new MockHttpServletResponse(), new Object())).isFalse();
    }
}

package com.ainexus.gateway.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ainexus.gateway.config.GatewayProperties;
import com.ainexus.gateway.route.ChannelRoute;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProxyServiceIoDiagnosticTest {
    private static final byte[] BODY = "{\"model\":\"test\",\"messages\":[{\"content\":\"secret prompt\"}]}".getBytes(StandardCharsets.UTF_8);

    private ProxyService service(OkHttpClient client) {
        ObjectMapper mapper = new ObjectMapper();
        GatewayProperties properties = new GatewayProperties();
        ChannelConcurrencyService concurrency = mock(ChannelConcurrencyService.class);
        when(concurrency.tryAcquire(any())).thenReturn(() -> {});
        GatewayRuntimeSettingsService settings = new GatewayRuntimeSettingsService(null, mapper);
        return new ProxyService(client, client, concurrency, mock(ChannelCircuitBreakerService.class),
                new UpstreamProtocolAdapter(mapper, properties), mapper, settings, properties,
                mock(GatewayConcurrencyService.class), mock(SessionRoutingService.class));
    }

    private ChannelRoute route(String name) {
        ChannelRoute route = new ChannelRoute();
        route.setChannelName(name);
        route.setModelName("test");
        route.setBaseUrl("http://example.test");
        route.setApiKey("secret-key");
        return route;
    }

    @Test
    void lastIoFailureWritesSafeDiagnosticAnd502() throws Exception {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            throw new SocketTimeoutException("secret prompt https://secret.example secret-key");
        }).build();
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        service(client).relayWithFailover(request, response, BODY, false, List.of(route("one")));
        assertThat(response.getStatus()).isEqualTo(502);
        assertThat((String) request.getAttribute("ainexus.audit.ioDiagnostic"))
                .contains("category=timeout", "stage=awaiting_upstream_response", "messages=1")
                .doesNotContain("secret", "https");
        assertThat(request.getAttribute("ainexus.audit.upstreamStatusCode")).isNull();
    }

    @Test
    void successfulFailoverDoesNotRetainPriorFailure() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            if (attempts.getAndIncrement() == 0) throw new SocketTimeoutException("secret");
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create("{}", null)).build();
        }).build();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("ainexus.audit.upstreamStatusCode", 503);
        request.setAttribute("ainexus.audit.firstTokenMs", 999L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        service(client).relayWithFailover(request, response, BODY, false, List.of(route("one"), route("two")));
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(request.getAttribute("ainexus.audit.ioDiagnostic")).isNull();
        assertThat(request.getAttribute("ainexus.audit.upstreamStatusCode")).isEqualTo(200);
        assertThat(request.getAttribute("ainexus.audit.firstTokenMs")).isNotEqualTo(999L);
    }
    @Test
    void diagnosticContainsOnlySafeLabelsAndCounts() throws Exception {
        ProxyService service = new ProxyService(null, null, null, null, null, new ObjectMapper(),
                null, null, null, null);
        Method method = ProxyService.class.getDeclaredMethod("ioDiagnostic", IOException.class,
                String.class, byte[].class, boolean.class, Integer.class);
        method.setAccessible(true);
        byte[] body = "{\"messages\":[{\"content\":\"secret prompt\"}],\"tools\":[{}]}".getBytes(StandardCharsets.UTF_8);
        String diagnostic = (String) method.invoke(service,
                new SocketTimeoutException("https://secret.example/key"), "awaiting_upstream_response", body, true, null);
        assertThat(diagnostic).contains("category=timeout", "stage=awaiting_upstream_response", "stream=true",
                "http_status=unknown", "messages=1", "tools=1", "body_bytes=" + body.length)
                .doesNotContain("secret", "https", "prompt");
    }
}

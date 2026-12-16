package com.ainexus.gateway.admin;

import com.ainexus.gateway.config.GatewayProperties;
import com.ainexus.gateway.entity.Channel;
import com.ainexus.gateway.entity.ChannelModel;
import com.ainexus.gateway.route.ChannelRoute;
import com.ainexus.gateway.service.RouteCacheService;
import com.ainexus.gateway.service.UpstreamProtocolAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChannelTestServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private ChannelTestService.TestResult run(String protocol, boolean stream, int status, String response, AtomicReference<String> request) {
        return run(protocol, stream, status, response, request, "http://localhost", null, new AtomicReference<>());
    }

    private ChannelTestService.TestResult run(String protocol, boolean stream, int status, String response, AtomicReference<String> request,
                                               String baseUrl, String path, AtomicReference<Request> captured) {
        var channel = new Channel();
        var binding = new ChannelModel(); binding.setModelName("public");
        var route = new ChannelRoute(); route.setProtocol(protocol); route.setBaseUrl(baseUrl); route.setRequestPath(path);
        route.setApiKey("key"); route.setModelName("public"); route.setUpstreamModelName("upstream");
        var cache = mock(RouteCacheService.class); when(cache.toRoute(channel, binding)).thenReturn(route);
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            captured.set(chain.request());
            var buffer = new okio.Buffer(); chain.request().body().writeTo(buffer); request.set(buffer.readUtf8());
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("test")
                    .body(ResponseBody.create(response, MediaType.get("text/event-stream"))).build();
        }).build();
        var service = new ChannelTestService(client, mapper, cache, new UpstreamProtocolAdapter(mapper, new GatewayProperties()));
        return service.test(channel, List.of(binding), null, null, stream).getFirst();
    }

    @Test void streamRequestUsesProductionUrlAndAcceptRules() {
        var captured = new AtomicReference<Request>(); var body = new AtomicReference<String>();
        run("openai", true, 200, "data: [DONE]\n\n", body, "http://localhost/api/v1/", null, captured);
        assertEquals("http://localhost/api/v1/chat/completions", captured.get().url().toString());
        assertEquals("text/event-stream", captured.get().header("Accept"));
        run("openai", true, 200, "data: [DONE]\n\n", body, "http://localhost/v1", "/v1/custom", captured);
        assertEquals("http://localhost/v1/v1/custom", captured.get().url().toString());
    }

    @Test void oversizedUnterminatedLineFailsWithoutLosingHttpStatus() {
        var result = run("openai", true, 200, "data: " + "x".repeat(1024 * 1024), new AtomicReference<>());
        assertFalse(result.success()); assertEquals(200, result.statusCode());
        assertTrue(result.errorMessage().contains("size limit"));
    }

    @Test void completionStreamRequiresDoneAndCollectsDeltas() {
        var request = new AtomicReference<String>();
        var result = run("openai", true, 200, ": ping\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"O\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"K\"}}]}\n\ndata: [DONE]\n\n", request);
        assertTrue(result.success()); assertEquals("OK", result.responsePreview()); assertTrue(request.get().contains("\"stream\":true"));
        assertFalse(run("openai", true, 200, "data: {\"choices\":[]}\n\n", request).success());
    }

    @Test void responsesStreamAndErrors() {
        var request = new AtomicReference<String>();
        var result = run("openai-responses", true, 200, "event: response.output_text.delta\ndata: {\"delta\":\"OK\"}\n\nevent: response.completed\ndata: {\"response\":{\"status\":\"completed\"}}\n\n", request);
        assertTrue(result.success(), result.errorMessage()); assertEquals("OK", result.responsePreview());
        result = run("openai", true, 200, "data: {\"error\":{\"message\":\"failed\"}}\n\n", request);
        assertFalse(result.success()); assertEquals("failed", result.errorMessage());
        assertFalse(run("openai", true, 429, "rate limited", request).success());
        assertFalse(run("openai-responses", true, 200, "data: [DONE]\n\n", request).success());
        assertFalse(run("openai-responses", true, 200, "event: response.completed\ndata: {\"response\":{\"status\":\"failed\"}}\n\n", request).success());
        result = run("openai", true, 200, "event: error\ndata: {\"message\":\"oops\"}", request);
        assertFalse(result.success()); assertTrue(result.errorMessage().contains("oops"));
        result = run("openai", true, 200, "data: invalid\n\n", request);
        assertFalse(result.success()); assertEquals(200, result.statusCode());
        assertTrue(run("openai", true, 200, "data: [DONE]", request).success());
    }

    @Test void nonStreamRemainsCompatibleAndAnthropicStreamIsRejected() {
        var request = new AtomicReference<String>();
        var result = run("openai", false, 200, "{\"choices\":[{\"message\":{\"content\":\"OK\"}}]}", request);
        assertTrue(result.success()); assertEquals("OK", result.responsePreview()); assertTrue(request.get().contains("\"stream\":false"));
        assertFalse(run("anthropic-messages", true, 200, "", request).success());
    }
}

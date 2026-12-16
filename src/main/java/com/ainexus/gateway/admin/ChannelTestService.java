package com.ainexus.gateway.admin;

import com.ainexus.gateway.entity.Channel;
import com.ainexus.gateway.entity.ChannelModel;
import com.ainexus.gateway.route.ChannelProtocol;
import com.ainexus.gateway.route.ChannelRoute;
import com.ainexus.gateway.service.RouteCacheService;
import com.ainexus.gateway.service.UpstreamProtocolAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** 管理端渠道连通性测试，不进入生产路由、限流、熔断或审计链路。 */
@Service
@RequiredArgsConstructor
public class ChannelTestService {

    private static final int MAX_BATCH_SIZE = 20;
    private static final int MAX_PARALLEL_TESTS = 4;
    private static final int MAX_RESPONSE_PREVIEW = 500;
    private static final String DEFAULT_PROMPT = "Reply with exactly: OK";

    @Qualifier("relayClient")
    private final OkHttpClient relayClient;
    private final ObjectMapper objectMapper;
    private final RouteCacheService routeCacheService;
    private final UpstreamProtocolAdapter upstreamProtocolAdapter;

    public List<TestResult> test(Channel channel, List<ChannelModel> bindings, List<String> modelNames, String prompt) {
        return test(channel, bindings, modelNames, prompt, false);
    }

    public List<TestResult> test(Channel channel, List<ChannelModel> bindings, List<String> modelNames, String prompt, boolean stream) {
        Map<String, ChannelModel> bindingByName = new LinkedHashMap<>();
        bindings.forEach(binding -> bindingByName.put(binding.getModelName(), binding));
        List<String> selected = modelNames == null || modelNames.isEmpty()
                ? new ArrayList<>(bindingByName.keySet()) : modelNames.stream().distinct().toList();
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("No channel models available to test");
        }
        if (selected.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("A batch can test at most " + MAX_BATCH_SIZE + " models");
        }
        for (String name : selected) {
            if (!bindingByName.containsKey(name)) {
                throw new IllegalArgumentException("Model is not bound to this channel: " + name);
            }
        }

        String effectivePrompt = StringUtils.hasText(prompt) ? prompt.trim() : DEFAULT_PROMPT;
        Semaphore permits = new Semaphore(MAX_PARALLEL_TESTS);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<TestResult>> futures = selected.stream()
                    .map(name -> CompletableFuture.supplyAsync(() -> {
                        permits.acquireUninterruptibly();
                        try {
                            return testOne(channel, bindingByName.get(name), effectivePrompt, stream);
                        } finally {
                            permits.release();
                        }
                    }, executor))
                    .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
    }

    private TestResult testOne(Channel channel, ChannelModel binding, String prompt, boolean stream) {
        long started = System.nanoTime();
        String publicModel = binding.getModelName();
        try {
            ChannelRoute route = routeCacheService.toRoute(channel, binding);
            String upstreamModel = StringUtils.hasText(route.getUpstreamModelName()) ? route.getUpstreamModelName() : publicModel;
            ObjectNode requestBody = objectMapper.createObjectNode();
            requestBody.put("model", upstreamModel);
            requestBody.putArray("messages").addObject().put("role", "user").put("content", prompt);
            requestBody.put("stream", stream);
            byte[] source = objectMapper.writeValueAsBytes(requestBody);
            UpstreamProtocolAdapter.AdaptedRequest adapted = upstreamProtocolAdapter.adaptRequest(source, stream, route);
            Request request = buildRequest(route, adapted, stream);

            try (Response response = relayClient.newBuilder().callTimeout(45, TimeUnit.SECONDS).build()
                    .newCall(request).execute()) {
                ResponseBody body = response.body();
                if (stream && response.isSuccessful()) {
                    try {
                        StreamResult result = readStream(body, ChannelProtocol.parse(route.getProtocol()));
                        return new TestResult(publicModel, upstreamModel, result.error() == null, response.code(),
                                elapsedMs(started), result.error() == null ? result.text() : null, result.error());
                    } catch (IOException e) {
                        return new TestResult(publicModel, upstreamModel, false, response.code(), elapsedMs(started), null, safeMessage(e));
                    }
                }
                byte[] bytes = body == null ? new byte[0] : body.bytes();
                int latency = elapsedMs(started);
                if (!response.isSuccessful()) {
                    return new TestResult(publicModel, upstreamModel, false, response.code(), latency, null,
                            preview(bytes));
                }
                byte[] normalized = upstreamProtocolAdapter.adaptResponse(bytes, response.code(), route);
                return new TestResult(publicModel, upstreamModel, true, response.code(), latency,
                        extractText(normalized), null);
            }
        } catch (Exception e) {
            return new TestResult(publicModel, binding.getUpstreamModelName(), false, null, elapsedMs(started), null,
                    safeMessage(e));
        }
    }

    private StreamResult readStream(ResponseBody body, ChannelProtocol protocol) throws IOException {
        if (body == null) return new StreamResult("", "Empty streaming response");
        StringBuilder text = new StringBuilder();
        StringBuilder data = new StringBuilder();
        String event = "";
        boolean completed = false;
        try (BufferedReader reader = new BufferedReader(body.charStream())) {
            String line;
            boolean eof = false;
            while (!eof) {
                line = readBoundedLine(reader);
                if (line == null) { eof = true; line = ""; }
                if (!line.isEmpty()) {
                    if (line.startsWith("data:")) {
                        if (!data.isEmpty()) data.append('\n');
                        String value = line.substring(5);
                        data.append(value.startsWith(" ") ? value.substring(1) : value);
                        if (data.length() > 1024 * 1024) throw new IOException("SSE event exceeds size limit");
                    } else if (line.startsWith("event:")) {
                        event = line.substring(6).trim();
                    }
                    continue;
                }
                if (!data.isEmpty()) {
                    String payload = data.toString();
                    if ("[DONE]".equals(payload.trim())) {
                        completed = protocol == ChannelProtocol.OPENAI_COMPLETIONS;
                        break;
                    }
                    JsonNode root = objectMapper.readTree(payload);
                    if (root == null || !root.isObject()) throw new IOException("Invalid SSE event");
                    String type = root.path("type").asText(event);
                    if ("error".equals(type) || root.hasNonNull("error") || "response.failed".equals(type)
                            || "response.incomplete".equals(type)) {
                        JsonNode error = root.hasNonNull("error") ? root.path("error") : root.path("response").path("error");
                        String message = error.path("message").asText("");
                        if (!StringUtils.hasText(message)) message = payload;
                        return new StreamResult("", preview(message.getBytes(StandardCharsets.UTF_8)));
                    }
                    String delta = protocol == ChannelProtocol.OPENAI_RESPONSES
                            ? ("response.output_text.delta".equals(type) ? root.path("delta").asText("") : "")
                            : root.path("choices").path(0).path("delta").path("content").asText("");
                    if (text.length() < MAX_RESPONSE_PREVIEW) text.append(delta, 0, Math.min(delta.length(), MAX_RESPONSE_PREVIEW - text.length()));
                    if (protocol == ChannelProtocol.OPENAI_RESPONSES && "response.completed".equals(type)) {
                        completed = "completed".equals(root.path("response").path("status").asText());
                        break;
                    }
                }
                data.setLength(0);
                event = "";
            }
        }
        return completed ? new StreamResult(text.toString(), null)
                : new StreamResult("", "Streaming response ended before completion");
    }

    private record StreamResult(String text, String error) { }

    private String readBoundedLine(BufferedReader reader) throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = reader.read()) != -1) {
            if (c == '\n') break;
            if (c == '\r') {
                reader.mark(1);
                if (reader.read() != '\n') reader.reset();
                break;
            }
            if (line.length() >= 1024 * 1024) throw new IOException("SSE line exceeds size limit");
            line.append((char) c);
        }
        return c == -1 && line.isEmpty() ? null : line.toString();
    }

    private Request buildRequest(ChannelRoute route, UpstreamProtocolAdapter.AdaptedRequest adapted, boolean stream) {
        boolean defaultPath = !StringUtils.hasText(route.getRequestPath());
        String path = defaultPath ? adapted.defaultPath() : route.getRequestPath();
        String baseUrl = route.getBaseUrl().replaceAll("/+$", "");
        if (defaultPath && baseUrl.endsWith("/v1") && path.startsWith("/v1/")) path = path.substring(3);
        if (!path.startsWith("/")) path = "/" + path;
        String url = baseUrl + path;
        String authHeader = adapted.authHeader() == null ? route.getAuthHeader() : adapted.authHeader();
        String authPrefix = adapted.authPrefix() == null ? route.getAuthPrefix() : adapted.authPrefix();
        Request.Builder builder = new Request.Builder().url(url)
                .post(RequestBody.create(adapted.body(), MediaType.get("application/json; charset=utf-8")))
                .header(authHeader, authPrefix + route.getApiKey());
        if (adapted.anthropicVersion() != null) builder.header("anthropic-version", adapted.anthropicVersion());
        route.getExtraHeaders().forEach(builder::header);
        if (stream) builder.header("Accept", "text/event-stream");
        return builder.build();
    }

    private String extractText(byte[] response) {
        try {
            JsonNode root = objectMapper.readTree(response);
            return root.path("choices").path(0).path("message").path("content").asText(preview(response));
        } catch (Exception ignored) {
            return preview(response);
        }
    }

    private String preview(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
        return text.length() <= MAX_RESPONSE_PREVIEW ? text : text.substring(0, MAX_RESPONSE_PREVIEW) + "...";
    }

    private String safeMessage(Exception e) {
        String message = e.getMessage();
        if (!StringUtils.hasText(message)) return e.getClass().getSimpleName();
        return message.length() <= MAX_RESPONSE_PREVIEW ? message : message.substring(0, MAX_RESPONSE_PREVIEW) + "...";
    }

    private int elapsedMs(long started) {
        return (int) Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    }

    public record TestResult(String modelName, String upstreamModelName, boolean success, Integer statusCode,
                             int latencyMs, String responsePreview, String errorMessage) { }
}

package com.ainexus.gateway.service;

import com.ainexus.gateway.common.BizException;
import com.ainexus.gateway.config.GatewayProperties;
import com.ainexus.gateway.route.ChannelProtocol;
import com.ainexus.gateway.route.ChannelRoute;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * OpenAI Chat Completions 客户端协议到各上游协议的最小适配层。
 *
 * <p>只在 route.protocol 不是 openai-completions 时重建 JSON；标准 OpenAI 渠道继续原始 byte[] 透传。
 * Responses 支持流式和非流式 Chat Completions 转换；Anthropic Messages 仅支持非流式。
 */
@Component
@RequiredArgsConstructor
public class UpstreamProtocolAdapter {

    private static final String ANTHROPIC_VERSION = "2023-06-01";
    // DeepSeek/serde identifies both the offending field and the exact rejected
    // variant. Do not match unrelated enum failures merely mentioning developer.
    private static final Pattern UNKNOWN_DEVELOPER_ROLE = Pattern.compile(
            "\\bmessages\\[\\d+\\]\\.role:\\s*unknown variant\\s+[`'\"]developer[`'\"]\\s*,\\s*expected one of\\b");

    private final ObjectMapper objectMapper;
    private final GatewayProperties gatewayProperties;

    public AdaptedRequest adaptRequest(byte[] openAiBody, boolean stream, ChannelRoute route) throws IOException {
        return adaptRequest(openAiBody, stream, route, false);
    }

    public AdaptedRequest adaptRequest(byte[] openAiBody, boolean stream, ChannelRoute route,
                                      boolean nativeResponsesClient) throws IOException {
        ChannelProtocol protocol = ChannelProtocol.parse(route.getProtocol());
        if (nativeResponsesClient && protocol == ChannelProtocol.OPENAI_RESPONSES) {
            String upstreamModel = route.getUpstreamModelName();
            if (upstreamModel == null || upstreamModel.isBlank()) {
                return new AdaptedRequest(openAiBody, defaultPath(protocol), "Authorization", "Bearer ", null);
            }
            JsonNode root = objectMapper.readTree(openAiBody);
            if (root != null && root.isObject()) {
                ((ObjectNode) root).put("model", upstreamModel);
                return new AdaptedRequest(write(root), defaultPath(protocol), "Authorization", "Bearer ", null);
            }
            return new AdaptedRequest(openAiBody, defaultPath(protocol), "Authorization", "Bearer ", null);
        }
        if (stream && protocol == ChannelProtocol.ANTHROPIC_MESSAGES) {
            throw BizException.unsupportedProtocolStream(protocol.value());
        }
        if (protocol == ChannelProtocol.OPENAI_COMPLETIONS) {
            return new AdaptedRequest(openAiBody, defaultPath(protocol), "Authorization", "Bearer ", null);
        }

        JsonNode root = objectMapper.readTree(openAiBody);
        if (!root.isObject()) {
            return new AdaptedRequest(openAiBody, defaultPath(protocol), null, null, null);
        }
        ObjectNode request = (ObjectNode) root;
        String upstreamModel = route.getUpstreamModelName();
        if (upstreamModel != null && !upstreamModel.isBlank()) {
            request.put("model", upstreamModel);
        }
        return switch (protocol) {
            case OPENAI_RESPONSES -> toResponses(request);
            case ANTHROPIC_MESSAGES -> toAnthropic(request);
            case OPENAI_COMPLETIONS -> throw new IllegalStateException("unreachable");
        };
    }

    /**
     * Preserve native developer semantics unless a legacy Chat Completions upstream
     * explicitly rejects that role. Only the role is changed; content, order, tool
     * correlation and all unknown extension fields remain intact. No persistent
     * capability cache: a channel can route to heterogeneous upstream models.
     */
    public AdaptedRequest adaptDeveloperRoleFallback(byte[] requestBody, int upstreamStatus,
                                                     byte[] errorBody, ChannelRoute route) throws IOException {
        if (ChannelProtocol.parse(route.getProtocol()) != ChannelProtocol.OPENAI_COMPLETIONS
                || (upstreamStatus != 400 && upstreamStatus != 422)) {
            return null;
        }
        JsonNode error;
        try {
            error = objectMapper.readTree(errorBody);
        } catch (IOException e) {
            return null; // An unrecognized error must still reach the client unchanged.
        }
        String message = error == null ? "" : error.path("error").path("message").asText("").toLowerCase(Locale.ROOT);
        boolean rejectedRole = message.contains("developer") && (
                UNKNOWN_DEVELOPER_ROLE.matcher(message).find()
                || message.contains("developer is not one of")
                || (message.contains("role") && (message.contains("not supported")
                || message.contains("unsupported") || message.contains("does not support")
                || message.contains("not allowed") || message.contains("not one of"))));
        if (!rejectedRole) {
            return null;
        }
        JsonNode request = objectMapper.readTree(requestBody);
        if (request == null || !request.isObject() || !request.path("messages").isArray()) {
            return null;
        }
        boolean changed = false;
        for (JsonNode item : request.path("messages")) {
            if (item.isObject() && "developer".equals(item.path("role").asText())) {
                ((ObjectNode) item).put("role", "system");
                changed = true;
            }
        }
        return changed ? new AdaptedRequest(write(request), defaultPath(ChannelProtocol.OPENAI_COMPLETIONS),
                "Authorization", "Bearer ", null) : null;
    }

    public byte[] adaptResponse(byte[] upstreamBody, int upstreamStatus, ChannelRoute route) throws IOException {
        if (upstreamStatus >= 400) {
            return upstreamBody;
        }
        return switch (ChannelProtocol.parse(route.getProtocol())) {
            case OPENAI_COMPLETIONS -> upstreamBody;
            case OPENAI_RESPONSES -> responsesToChatCompletion(upstreamBody, route);
            case ANTHROPIC_MESSAGES -> anthropicToChatCompletion(upstreamBody, route);
        };
    }

    public String defaultPath(ChannelProtocol protocol) {
        return switch (protocol) {
            case OPENAI_COMPLETIONS -> "/v1/chat/completions";
            case OPENAI_RESPONSES -> "/v1/responses";
            case ANTHROPIC_MESSAGES -> "/v1/messages";
        };
    }

    private AdaptedRequest toResponses(ObjectNode source) throws IOException {
        ObjectNode target = objectMapper.createObjectNode();
        target.set("model", source.get("model"));
        ArrayNode input = target.putArray("input");
        JsonNode messages = source.path("messages");
        if (messages.isArray()) {
            for (JsonNode message : messages) {
                String role = message.path("role").asText("user");
                if ("tool".equals(role)) {
                    ObjectNode result = input.addObject();
                    result.put("type", "function_call_output");
                    result.put("call_id", message.path("tool_call_id").asText());
                    result.put("output", message.path("content").asText(""));
                    continue;
                }
                JsonNode content = message.path("content");
                if (!content.isNull() && !content.isMissingNode()) {
                    ObjectNode item = input.addObject();
                    item.put("role", role);
                    if (content.isTextual()) item.put("content", content.asText());
                    else item.set("content", content);
                }
                for (JsonNode toolCall : message.path("tool_calls")) {
                    ObjectNode call = input.addObject();
                    call.put("type", "function_call");
                    call.put("call_id", toolCall.path("id").asText());
                    call.put("name", toolCall.path("function").path("name").asText());
                    call.put("arguments", toolCall.path("function").path("arguments").asText("{}"));
                }
            }
        }
        copyIfPresent(source, target, "temperature", "top_p", "max_output_tokens", "metadata", "stream", "parallel_tool_calls");
        JsonNode toolChoice = source.path("tool_choice");
        if (toolChoice.isTextual()) target.set("tool_choice", toolChoice);
        else if (toolChoice.isObject() && "function".equals(toolChoice.path("type").asText())) {
            ObjectNode choice = target.putObject("tool_choice");
            choice.put("type", "function");
            choice.put("name", toolChoice.path("function").path("name").asText());
        }
        if (source.path("tools").isArray()) {
            ArrayNode tools = target.putArray("tools");
            for (JsonNode tool : source.path("tools")) {
                if (!"function".equals(tool.path("type").asText())) continue;
                ObjectNode function = tools.addObject();
                function.put("type", "function");
                JsonNode definition = tool.path("function");
                if (definition.isObject()) copyIfPresent((ObjectNode) definition, function, "name", "description", "parameters", "strict");
            }
        }
        if (source.has("max_completion_tokens") && !target.has("max_output_tokens")) {
            target.set("max_output_tokens", source.get("max_completion_tokens"));
        }
        if (source.has("max_tokens") && !target.has("max_output_tokens")) {
            target.set("max_output_tokens", source.get("max_tokens"));
        }
        return new AdaptedRequest(write(target), defaultPath(ChannelProtocol.OPENAI_RESPONSES), "Authorization", "Bearer ", null);
    }

    private AdaptedRequest toAnthropic(ObjectNode source) throws IOException {
        ObjectNode target = objectMapper.createObjectNode();
        target.set("model", source.get("model"));
        target.put("max_tokens", source.path("max_tokens").asInt(source.path("max_completion_tokens").asInt(1024)));
        copyIfPresent(source, target, "temperature", "top_p", "top_k", "stop_sequences");

        ArrayNode messages = target.putArray("messages");
        ArrayNode sourceMessages = source.withArray("messages");
        for (JsonNode message : sourceMessages) {
            String role = message.path("role").asText("user");
            if ("system".equals(role)) {
                appendSystem(target, message.path("content"));
                continue;
            }
            ObjectNode targetMessage = messages.addObject();
            targetMessage.put("role", "assistant".equals(role) ? "assistant" : "user");
            JsonNode content = message.path("content");
            if (content.isTextual()) {
                targetMessage.put("content", content.asText());
            } else if (!content.isMissingNode()) {
                targetMessage.set("content", content);
            }
        }
        addAnthropicCacheCheckpoint(target, messages);
        return new AdaptedRequest(write(target), defaultPath(ChannelProtocol.ANTHROPIC_MESSAGES), "x-api-key", "", ANTHROPIC_VERSION);
    }

    private void appendSystem(ObjectNode target, JsonNode content) {
        if (content.isTextual()) {
            target.put("system", content.asText());
        } else if (!content.isMissingNode()) {
            target.set("system", content);
        }
    }

    /** Adds one checkpoint only for a stable, sizeable system prefix; short one-shot prompts cost more to write than save. */
    private void addAnthropicCacheCheckpoint(ObjectNode target, ArrayNode messages) {
        GatewayProperties.PromptCache cache = gatewayProperties.getPromptCache();
        JsonNode system = target.path("system");
        if (!cache.isAnthropicCacheControl() || !system.isTextual() || system.asText().length() < cache.getMinCacheableChars()) {
            return;
        }
        ArrayNode blocks = objectMapper.createArrayNode();
        ObjectNode block = blocks.addObject();
        block.put("type", "text");
        block.put("text", system.asText());
        block.putObject("cache_control").put("type", "ephemeral");
        target.set("system", blocks);
    }

    private byte[] responsesToChatCompletion(byte[] body, ChannelRoute route) throws IOException {
        JsonNode root = objectMapper.readTree(body);
        String content = root.path("output_text").asText(null);
        if (content == null) {
            StringBuilder result = new StringBuilder();
            for (JsonNode output : root.withArray("output")) {
                for (JsonNode item : output.withArray("content")) {
                    if ("output_text".equals(item.path("type").asText())) {
                        result.append(item.path("text").asText());
                    }
                }
            }
            content = result.toString();
        }
        ObjectNode converted = chatCompletionEnvelope(route, root.path("id").asText(null), content);
        copyUsage(converted, root.path("usage"));
        return write(converted);
    }

    private byte[] anthropicToChatCompletion(byte[] body, ChannelRoute route) throws IOException {
        JsonNode root = objectMapper.readTree(body);
        StringBuilder content = new StringBuilder();
        for (JsonNode item : root.withArray("content")) {
            if ("text".equals(item.path("type").asText())) {
                content.append(item.path("text").asText());
            }
        }
        ObjectNode converted = chatCompletionEnvelope(route, root.path("id").asText(null), content.toString());
        copyUsage(converted, root.path("usage"));
        return write(converted);
    }

    private void copyUsage(ObjectNode converted, JsonNode upstreamUsage) {
        UsageMetrics metrics = UsageMetrics.fromUsage(upstreamUsage);
        if (metrics == null) {
            return;
        }
        ObjectNode usage = converted.putObject("usage");
        long inputTokens = metrics.inputTokens() == null ? 0 : metrics.inputTokens();
        long outputTokens = metrics.outputTokens() == null ? 0 : metrics.outputTokens();
        long cacheTokens = metrics.cacheReadTokens() == null ? 0 : metrics.cacheReadTokens();
        // Preserve OpenAI's public usage convention: prompt_tokens includes cache reads.
        // Audit parsing splits it back into non-cached input and cache_tokens.
        usage.put("prompt_tokens", inputTokens + cacheTokens);
        usage.put("completion_tokens", outputTokens);
        usage.put("total_tokens", inputTokens + outputTokens + cacheTokens);
        if (metrics.cacheReadTokens() != null || metrics.cacheWriteTokens() != null) {
            ObjectNode details = usage.putObject("prompt_tokens_details");
            if (metrics.cacheReadTokens() != null) details.put("cached_tokens", metrics.cacheReadTokens());
            if (metrics.cacheWriteTokens() != null) details.put("cache_creation_tokens", metrics.cacheWriteTokens());
        }
    }

    private ObjectNode chatCompletionEnvelope(ChannelRoute route, String id, String content) {
        ObjectNode result = objectMapper.createObjectNode();
        result.put("id", id == null || id.isBlank() ? "chatcmpl-ainexus" : id);
        result.put("object", "chat.completion");
        result.put("created", Instant.now().getEpochSecond());
        result.put("model", route.getModelName());
        ObjectNode choice = result.putArray("choices").addObject();
        choice.put("index", 0);
        choice.putObject("message").put("role", "assistant").put("content", content == null ? "" : content);
        choice.put("finish_reason", "stop");
        return result;
    }

    private void copyIfPresent(ObjectNode from, ObjectNode to, String... fields) {
        for (String field : fields) {
            if (from.has(field)) {
                to.set(field, from.get(field));
            }
        }
    }

    private byte[] write(JsonNode node) throws IOException {
        return objectMapper.writeValueAsBytes(node);
    }

    public record AdaptedRequest(byte[] body, String defaultPath, String authHeader, String authPrefix,
                                 String anthropicVersion) { }
}

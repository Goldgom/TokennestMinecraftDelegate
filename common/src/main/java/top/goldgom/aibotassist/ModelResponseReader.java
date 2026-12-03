package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;

/**
 * Decodes size-bounded HTTP responses from OpenAI Chat Completions or Responses endpoints,
 * transparently supporting both standard JSON payloads and SSE (text/event-stream) gateways.
 * Incomplete or truncated streams are rejected before any game tool can execute.
 */
public final class ModelResponseReader {
    private ModelResponseReader() {}

    public static JsonObject parse(String body, String contentType) {
        if (body == null || body.isBlank()) {
            throw new ModelProtocol.ResponseFailure("模型服务返回空响应体。", true);
        }
        String trimmed = body.stripLeading();
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (!ct.startsWith("text/event-stream")
                && !trimmed.startsWith("data:")
                && !trimmed.startsWith("event:")
                && !trimmed.startsWith(":")) {
            return JsonParser.parseString(trimmed).getAsJsonObject();
        }
        StreamAssembler state = new StreamAssembler();
        StringBuilder data = new StringBuilder();
        String event = "";
        for (String line : body.split("\\r\\n|\\n|\\r", -1)) {
            if (line.isEmpty()) {
                if (!data.isEmpty()) state.accept(event, data.toString());
                data.setLength(0);
                event = "";
            } else if (line.startsWith("data:")) {
                if (!data.isEmpty()) data.append('\n');
                data.append(stripFieldPrefix(line, 5));
            } else if (line.startsWith("event:")) {
                event = stripFieldPrefix(line, 6);
            }
        }
        if (!data.isEmpty()) state.accept(event, data.toString());
        return state.finish();
    }

    private static String stripFieldPrefix(String line, int offset) {
        String v = line.substring(offset);
        return v.startsWith(" ") ? v.substring(1) : v;
    }

    private static final class ToolDelta {
        String id = "";
        String name = "";
        final StringBuilder arguments = new StringBuilder();
    }

    private static final class StreamAssembler {
        // Responses API SSE state
        boolean responsesMode;
        final SortedMap<Integer, JsonObject> completedItems = new TreeMap<>();
        final StringBuilder responsesTextFallback = new StringBuilder();
        JsonObject responsesTerminal;

        // Chat Completions SSE state
        boolean chatMode;
        final StringBuilder chatContent = new StringBuilder();
        final SortedMap<Integer, ToolDelta> chatToolCalls = new TreeMap<>();
        int reasoningChars;
        JsonObject lastUsage;
        String finishReason;
        boolean sawDoneMarker;

        void accept(String event, String data) {
            String trimmed = data.trim();
            if (trimmed.isEmpty()) return;
            if (trimmed.equals("[DONE]")) {
                sawDoneMarker = true;
                return;
            }
            JsonObject envelope = JsonParser.parseString(trimmed).getAsJsonObject();
            if (envelope.has("usage") && envelope.get("usage").isJsonObject()) {
                lastUsage = envelope.getAsJsonObject("usage");
            }
            String type = envelope.has("type") && envelope.get("type").isJsonPrimitive()
                ? envelope.get("type").getAsString()
                : event;

            if (envelope.has("error") && !envelope.get("error").isJsonNull() && !type.startsWith("response.")) {
                throw new ModelProtocol.ResponseFailure("模型流式响应返回错误；未执行本轮工具。", isTransientError(envelope));
            }

            if (type.startsWith("response.") || type.equals("error")) {
                responsesMode = true;
                acceptResponsesEvent(type, envelope);
                return;
            }
            if (envelope.has("choices") && envelope.get("choices").isJsonArray()) {
                chatMode = true;
                acceptChatChunk(envelope.getAsJsonArray("choices"));
            }
        }

        private void acceptResponsesEvent(String type, JsonObject envelope) {
            if (type.equals("error") || type.equals("response.failed")
                    || type.equals("response.incomplete") || type.equals("response.cancelled")) {
                throw new ModelProtocol.ResponseFailure("Responses 流式生成未完成或失败；未执行本轮工具。", isTransientError(envelope));
            }
            if (type.equals("response.output_text.delta") && envelope.has("delta") && !envelope.get("delta").isJsonNull()) {
                responsesTextFallback.append(envelope.get("delta").getAsString());
            } else if (type.equals("response.output_item.done")) {
                int index = envelope.has("output_index") ? envelope.get("output_index").getAsInt() : completedItems.size();
                if (index < 0 || index >= 4096) throw new ModelProtocol.ResponseFailure("Responses 输出项序号超出范围。", false);
                JsonObject item = envelope.getAsJsonObject("item");
                if (item == null) throw new ModelProtocol.ResponseFailure("Responses 已完成输出项缺少内容。", true);
                completedItems.put(index, item.deepCopy());
            } else if (type.equals("response.completed") || type.equals("response.done")) {
                if (responsesTerminal != null) throw new ModelProtocol.ResponseFailure("Responses 返回重复完成事件。", false);
                responsesTerminal = envelope.getAsJsonObject("response");
                if (responsesTerminal == null
                        || !responsesTerminal.has("status")
                        || !"completed".equals(responsesTerminal.get("status").getAsString())
                        || (responsesTerminal.has("error") && !responsesTerminal.get("error").isJsonNull())) {
                    throw new ModelProtocol.ResponseFailure("Responses 流式响应未处于 completed 状态；未执行本轮工具。", false);
                }
            }
        }

        private void acceptChatChunk(JsonArray choices) {
            if (choices.isEmpty() || !choices.get(0).isJsonObject()) return;
            JsonObject choice = choices.get(0).getAsJsonObject();
            if (choice.has("finish_reason") && !choice.get("finish_reason").isJsonNull()) {
                finishReason = choice.get("finish_reason").getAsString();
            }
            if (choice.has("message") && choice.get("message").isJsonObject() && !choice.has("delta")) {
                // Single-event full message wrapped in SSE data:
                JsonObject msg = choice.getAsJsonObject("message");
                if (msg.has("reasoning_content") && !msg.get("reasoning_content").isJsonNull()) {
                    reasoningChars += msg.get("reasoning_content").getAsString().length();
                }
                if (msg.has("content") && !msg.get("content").isJsonNull()) {
                    chatContent.append(msg.get("content").getAsString());
                }
                if (msg.has("tool_calls") && msg.get("tool_calls").isJsonArray()) {
                    int idx = 0;
                    for (JsonElement el : msg.getAsJsonArray("tool_calls")) {
                        JsonObject tc = el.getAsJsonObject();
                        JsonObject fn = tc.getAsJsonObject("function");
                        ToolDelta d = chatToolCalls.computeIfAbsent(idx++, k -> new ToolDelta());
                        if (tc.has("id") && !tc.get("id").isJsonNull()) d.id = tc.get("id").getAsString();
                        if (fn != null) {
                            if (fn.has("name") && !fn.get("name").isJsonNull()) d.name = fn.get("name").getAsString();
                            if (fn.has("arguments") && !fn.get("arguments").isJsonNull()) d.arguments.append(fn.get("arguments").getAsString());
                        }
                    }
                }
                if (finishReason == null) finishReason = "stop";
                return;
            }
            JsonObject delta = choice.has("delta") && choice.get("delta").isJsonObject()
                ? choice.getAsJsonObject("delta")
                : null;
            if (delta == null) return;
            if (delta.has("reasoning_content") && !delta.get("reasoning_content").isJsonNull()) {
                reasoningChars += delta.get("reasoning_content").getAsString().length();
            }
            if (delta.has("content") && !delta.get("content").isJsonNull()) {
                chatContent.append(delta.get("content").getAsString());
            }
            if (delta.has("tool_calls") && delta.get("tool_calls").isJsonArray()) {
                for (JsonElement el : delta.getAsJsonArray("tool_calls")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject tc = el.getAsJsonObject();
                    int index = tc.has("index") ? tc.get("index").getAsInt() : 0;
                    if (index < 0 || index >= 128) throw new ModelProtocol.ResponseFailure("工具调用流序号超出限制。", false);
                    ToolDelta target = chatToolCalls.computeIfAbsent(index, k -> new ToolDelta());
                    if (tc.has("id") && !tc.get("id").isJsonNull()) {
                        String idPart = tc.get("id").getAsString();
                        if (!idPart.isEmpty() && target.id.isEmpty()) {
                            target.id = idPart;
                        }
                    }
                    if (tc.has("function") && tc.get("function").isJsonObject()) {
                        JsonObject fn = tc.getAsJsonObject("function");
                        if (fn.has("name") && !fn.get("name").isJsonNull()) {
                            String namePart = fn.get("name").getAsString();
                            if (!namePart.isEmpty()) {
                                if (target.name.isEmpty()) target.name = namePart;
                                else if (!target.name.equals(namePart)) target.name += namePart;
                            }
                        }
                        if (fn.has("arguments") && !fn.get("arguments").isJsonNull()) {
                            target.arguments.append(fn.get("arguments").getAsString());
                        }
                    }
                }
            }
        }

        private static boolean isTransientError(JsonObject envelope) {
            JsonObject err = envelope.get("error") instanceof JsonObject e ? e : envelope;
            if (envelope.get("response") instanceof JsonObject r && r.get("error") instanceof JsonObject re) err = re;
            for (String key : List.of("type", "code")) {
                if (err.get(key) instanceof JsonPrimitive p && p.isString()) {
                    String code = p.getAsString().toLowerCase(Locale.ROOT);
                    if (code.contains("server_error") || code.contains("rate_limit") || code.contains("timeout") || code.contains("overloaded")) {
                        return true;
                    }
                }
            }
            return false;
        }

        JsonObject finish() {
            if (responsesMode) {
                if (responsesTerminal == null) {
                    throw new ModelProtocol.ResponseFailure("Responses 流式传输中断，缺少完成事件；未执行本轮工具。", true);
                }
                JsonArray output = responsesTerminal.getAsJsonArray("output");
                if ((output == null || output.isEmpty()) && !completedItems.isEmpty()) {
                    output = new JsonArray();
                    completedItems.values().forEach(output::add);
                    responsesTerminal.add("output", output);
                } else if ((output == null || output.isEmpty()) && !responsesTextFallback.isEmpty()) {
                    output = new JsonArray();
                    JsonObject msg = new JsonObject();
                    msg.addProperty("type", "message");
                    JsonArray content = new JsonArray();
                    JsonObject textPart = new JsonObject();
                    textPart.addProperty("type", "output_text");
                    textPart.addProperty("text", responsesTextFallback.toString());
                    content.add(textPart);
                    msg.add("content", content);
                    output.add(msg);
                    responsesTerminal.add("output", output);
                }
                return responsesTerminal;
            }
            if (chatMode) {
                if (finishReason == null && !sawDoneMarker) {
                    throw new ModelProtocol.ResponseFailure("Chat 流式响应中断，缺少结束标记；未执行本轮工具。", true);
                }
                if (finishReason == null && chatContent.isEmpty() && chatToolCalls.isEmpty()) {
                    throw new ModelProtocol.ResponseFailure("模型流式连接提前结束（未收到 finish_reason，已接收推理字符=" + reasoningChars + "）；未执行本轮工具。", true);
                }
                if ("length".equals(finishReason) && !chatToolCalls.isEmpty()) {
                    throw new ModelProtocol.ResponseFailure("模型输出因 token 上限被截断，工具参数不完整；未执行本轮工具。", false);
                }
                JsonObject root = new JsonObject();
                if (lastUsage != null) {
                    root.add("usage", lastUsage);
                }
                if ("length".equals(finishReason) && chatContent.isEmpty() && chatToolCalls.isEmpty()) {
                    throw new ModelProtocol.ThinkingLimitFailure(
                        "模型深度思考耗尽了单轮输出 token 上限" + ModelProtocol.usageHint(root) + "，未留出生成工具调用或文本回复的空间；建议按子模块分阶段建造或调低思考强度。");
                }
                JsonObject message = new JsonObject();
                message.addProperty("role", "assistant");
                message.addProperty("content", chatContent.toString());
                if (!chatToolCalls.isEmpty()) {
                    JsonArray calls = new JsonArray();
                    for (ToolDelta d : chatToolCalls.values()) {
                        JsonObject call = new JsonObject();
                        call.addProperty("id", d.id);
                        call.addProperty("type", "function");
                        JsonObject fn = new JsonObject();
                        fn.addProperty("name", d.name);
                        fn.addProperty("arguments", d.arguments.toString());
                        call.add("function", fn);
                        calls.add(call);
                    }
                    message.add("tool_calls", calls);
                }
                JsonObject choice = new JsonObject();
                if (finishReason != null) {
                    choice.addProperty("finish_reason", finishReason);
                }
                choice.add("message", message);
                JsonArray choices = new JsonArray();
                choices.add(choice);
                root.add("choices", choices);
                return root;
            }
            throw new ModelProtocol.ResponseFailure("无法识别的模型流式响应格式。", true);
        }
    }
}

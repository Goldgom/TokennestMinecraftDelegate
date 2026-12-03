package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ModelResponseReaderTest {
    @Test
    void decodesResponsesSseAndRestoresCompletedItemsWhenFinalOutputOmitted() {
        String sse = """
            event: response.output_item.done
            data: {"type":"response.output_item.done","output_index":0,"item":{"type":"message","content":[{"type":"output_text","text":"Checking world"}]}}

            event: response.output_item.done
            data: {"type":"response.output_item.done","output_index":1,"item":{"type":"function_call","call_id":"call_1","name":"observe_world","arguments":""}}

            event: response.completed
            data: {"type":"response.completed","response":{"status":"completed","output":[]}}

            data: [DONE]
            """;
        JsonObject raw = ModelResponseReader.parse(sse, "text/event-stream; charset=utf-8");
        JsonObject msg = ModelProtocol.message("responses", raw);
        assertEquals("Checking world", msg.get("content").getAsString());
        JsonObject tc = msg.getAsJsonArray("tool_calls").get(0).getAsJsonObject();
        assertEquals("call_1", tc.get("id").getAsString());
        assertEquals("observe_world", tc.getAsJsonObject("function").get("name").getAsString());
        assertEquals("{}", tc.getAsJsonObject("function").get("arguments").getAsString());
    }

    @Test
    void decodesChatCompletionsSseWithStreamedToolArguments() {
        String sse = """
            data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"Let me "},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"content":"inspect."},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"tc_9","type":"function","function":{"name":"inspect_area","arguments":"{\\"rad"}}]},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"ius\\":8}"}}]},"finish_reason":"tool_calls"}]}

            data: [DONE]
            """;
        JsonObject raw = ModelResponseReader.parse(sse, "text/event-stream");
        JsonObject msg = ModelProtocol.message("chat", raw);
        assertEquals("Let me inspect.", msg.get("content").getAsString());
        JsonObject fn = msg.getAsJsonArray("tool_calls").get(0).getAsJsonObject().getAsJsonObject("function");
        assertEquals("inspect_area", fn.get("name").getAsString());
        assertEquals("{\"radius\":8}", fn.get("arguments").getAsString());
    }

    @Test
    void rejectsInterruptedOrLengthTruncatedToolStreamsBeforeToolExecution() {
        String missingCompletion = """
            event: response.output_item.done
            data: {"type":"response.output_item.done","output_index":0,"item":{"type":"function_call","call_id":"c1","name":"execute_task","arguments":"{}"}}
            """;
        var err1 = assertThrows(ModelProtocol.ResponseFailure.class,
            () -> ModelResponseReader.parse(missingCompletion, "text/event-stream"));
        assertTrue(err1.retryable());

        String truncatedToolCall = """
            data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"execute_task","arguments":"{\\"token\\":\\"abc"}}]},"finish_reason":"length"}]}

            data: [DONE]
            """;
        var err2 = assertThrows(ModelProtocol.ResponseFailure.class,
            () -> ModelResponseReader.parse(truncatedToolCall, "text/event-stream"));
        assertFalse(err2.retryable());

        String thinkingExhaustedMaxTokens = """
            data: {"choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"reasoning_content":"Exhaustive coordinate search..."},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"content":""},"finish_reason":"length"}],"usage":{"completion_tokens":65536,"completion_tokens_details":{"reasoning_tokens":65536}}}

            data: [DONE]
            """;
        var err3 = assertThrows(ModelProtocol.ThinkingLimitFailure.class,
            () -> ModelResponseReader.parse(thinkingExhaustedMaxTokens, "text/event-stream"));
        assertTrue(err3.retryable());
        assertTrue(err3.getMessage().contains("65536"));

        String prematureDoneWithoutFinishReason = """
            data: {"choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}

            data: [DONE]
            """;
        var err4 = assertThrows(ModelProtocol.ResponseFailure.class,
            () -> ModelResponseReader.parse(prematureDoneWithoutFinishReason, "text/event-stream"));
        assertTrue(err4.retryable());
        assertTrue(err4.getMessage().contains("finish_reason"));
    }

    @Test
    void deduplicatesRepeatedToolIdAndNameInGeminiCompatibleSseGateways() {
        String sse = """
            data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_gem_1","type":"function","function":{"name":"execute_task","arguments":"{\\"token\\":\\"t1\\","}}]},"finish_reason":null}]}

            data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_gem_1","type":"function","function":{"name":"execute_task","arguments":"\\"plan\\":{\\"reply\\":\\"ok\\"}}"}}]},"finish_reason":"tool_calls"}]}
            """;
        JsonObject raw = ModelResponseReader.parse(sse, "text/event-stream");
        JsonObject msg = ModelProtocol.message("chat", raw);
        JsonObject tc = msg.getAsJsonArray("tool_calls").get(0).getAsJsonObject();
        assertEquals("call_gem_1", tc.get("id").getAsString());
        assertEquals("execute_task", tc.getAsJsonObject("function").get("name").getAsString());
        assertEquals("{\"token\":\"t1\",\"plan\":{\"reply\":\"ok\"}}", tc.getAsJsonObject("function").get("arguments").getAsString());
    }
}

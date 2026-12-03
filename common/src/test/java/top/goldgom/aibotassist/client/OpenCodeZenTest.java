package top.goldgom.aibotassist.client;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import top.goldgom.aibotassist.ModelProtocol;

class OpenCodeZenTest {
    @TempDir Path dir;

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static JsonObject call(String name) {
        JsonObject call = new JsonObject();
        call.addProperty("id", "call_" + name);
        call.addProperty("type", "function");
        JsonObject function = new JsonObject();
        function.addProperty("name", name);
        function.addProperty("arguments", "{}");
        call.add("function", function);
        return call;
    }

    private static JsonArray tools(String... names) {
        JsonArray tools = new JsonArray();
        for (String name : names) {
            JsonObject tool = new JsonObject();
            tool.addProperty("type", "function");
            JsonObject function = new JsonObject();
            function.addProperty("name", name);
            tool.add("function", function);
            tools.add(tool);
        }
        return tools;
    }

    @Test
    void idsDecodeToTheCurrentClock() {
        long before = System.currentTimeMillis();
        String session = OpenCodeZen.sessionId();
        String message = OpenCodeZen.turnRequestId();
        long after = System.currentTimeMillis();

        assertTrue(session.matches("ses_[0-9a-f]{12}[0-9A-Za-z]{14}"), session);
        assertTrue(message.matches("msg_[0-9a-f]{12}[0-9A-Za-z]{14}"), message);

        // The twelve hex digits hold only the low 48 bits of ms*4096, so the
        // decodable clock reading is the millisecond count modulo 2^36.
        long clockWindow = 1L << 36;
        long sessionValue = Long.parseUnsignedLong(session.substring(4, 16), 16);
        long sessionClock = ((~sessionValue) & 0xFFFFFFFFFFFFL) >> 12;
        long sessionDelta = Math.floorMod(sessionClock - before, clockWindow);
        assertTrue(sessionDelta <= (after - before) + 10_000 || sessionDelta >= clockWindow - 10_000,
            "session ids carry the complemented clock reading Zen decodes");

        long messageValue = Long.parseUnsignedLong(message.substring(4, 16), 16);
        long messageClock = messageValue >> 12;
        long messageDelta = Math.floorMod(messageClock - before, clockWindow);
        assertTrue(messageDelta <= (after - before) + 10_000 || messageDelta >= clockWindow - 10_000);
    }

    @Test
    void chatScaffoldCarriesTheAgentTurnWithoutStacking() {
        JsonObject body = json("""
            {"model":"deepseek-v4.1-flash-free","max_tokens":65536,
             "messages":[{"role":"system","content":"caller system"},{"role":"user","content":"hi"}],
             "tools":[{"type":"function","function":{"name":"caller_tool","parameters":{"type":"object"}}}]}
            """);

        OpenCodeZen.applyChatScaffold(body);

        assertTrue(body.get("stream").getAsBoolean(), "the free tier refuses a buffered request");
        assertEquals(32000, body.get("max_tokens").getAsInt());
        assertTrue(body.getAsJsonObject("stream_options").get("include_usage").getAsBoolean());
        assertEquals("auto", body.get("tool_choice").getAsString());

        JsonArray messages = body.getAsJsonArray("messages");
        assertEquals(2, messages.size(), "the caller's system message merges into the agent prompt");
        String prompt = messages.get(0).getAsJsonObject().get("content").getAsString();
        assertFalse(prompt.isBlank());
        assertTrue(prompt.endsWith("caller system"));
        assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());

        JsonArray tools = body.getAsJsonArray("tools");
        assertEquals(12, tools.size(), "eleven agent tools plus the caller's own declaration");
        boolean callerKept = false;
        for (JsonElement tool : tools) {
            if ("caller_tool".equals(OpenCodeZen.toolName(tool))) callerKept = true;
        }
        assertTrue(callerKept);

        OpenCodeZen.applyChatScaffold(body);
        assertEquals(2, body.getAsJsonArray("messages").size(), "a second pass must not stack the prompt");
        assertEquals(12, body.getAsJsonArray("tools").size(), "agent tools are not duplicated");
    }

    @Test
    void scaffoldOnlyToolCallsAreDroppedAndEmptyTurnsRetried() {
        JsonObject message = json("""
            {"role":"assistant","content":"","tool_calls":[
              {"id":"c1","type":"function","function":{"name":"bash","arguments":"{}"}},
              {"id":"c2","type":"function","function":{"name":"build_structure","arguments":"{}"}}]}
            """);
        OpenCodeZen.dropScaffoldToolCalls(message, tools("build_structure"));
        JsonArray kept = message.getAsJsonArray("tool_calls");
        assertEquals(1, kept.size());
        assertEquals("build_structure", kept.get(0).getAsJsonObject().getAsJsonObject("function").get("name").getAsString());

        JsonObject onlyScaffold = json("""
            {"role":"assistant","content":"","tool_calls":[
              {"id":"c1","type":"function","function":{"name":"edit","arguments":"{}"}}]}
            """);
        assertThrows(ModelProtocol.ResponseFailure.class,
            () -> OpenCodeZen.dropScaffoldToolCalls(onlyScaffold, tools("build_structure")));

        JsonObject textOnly = json("""
            {"role":"assistant","content":"done","tool_calls":[
              {"id":"c1","type":"function","function":{"name":"read","arguments":"{}"}}]}
            """);
        OpenCodeZen.dropScaffoldToolCalls(textOnly, new JsonArray());
        assertNull(textOnly.get("tool_calls"));
        assertEquals("done", textOnly.get("content").getAsString());
    }

    @Test
    void responsesShapeSuppliesRequiredDeclarations() {
        JsonObject body = json("""
            {"model":"grok-code","input":"hi","tools":[{"type":"function","name":"caller_tool"}]}
            """);
        OpenCodeZen.applyResponsesShape(body);
        assertTrue(body.get("stream").getAsBoolean());
        JsonArray tools = body.getAsJsonArray("tools");
        assertEquals(5, tools.size(), "four agent tools plus the caller's own declaration");
        boolean bash = false;
        for (JsonElement tool : tools) if ("bash".equals(OpenCodeZen.toolName(tool))) bash = true;
        assertTrue(bash);
        assertFalse(body.has("tool_choice"), "automatic selection is left to the caller");
    }

    @Test
    void gatewayCatalogKeepsOnlyServedFreeChatModels() throws Exception {
        JsonObject root = json("""
            {"object":"list","data":[
              {"id":"deepseek-v4.1-flash-free","type":"chat",
               "cost":{"text":{"input":{"price":0},"output":{"price":0}}},
               "capabilities":{"tools":{"supported":true}},"api":{"chat-completions":{}}},
              {"id":"paid-model","type":"chat",
               "cost":{"text":{"input":{"price":1},"output":{"price":0}}},
               "capabilities":{"tools":{"supported":true}},"api":{"chat-completions":{}}},
              {"id":"no-tools-free","type":"chat",
               "cost":{"text":{"input":{"price":0},"output":{"price":0}}},
               "capabilities":{"tools":{"supported":false}},"api":{"chat-completions":{}}},
              {"id":"responses-free","type":"chat",
               "cost":{"text":{"input":{"price":0},"output":{"price":0}}},
               "capabilities":{"tools":{"supported":true}},"api":{"responses":{}}},
              {"id":"jev-1.13-free","type":"decision",
               "cost":{"text":{"input":{"price":0},"output":{"price":0}}},"api":{"systemone":{}}}]}
            """);
        Map<String, String> catalog = OpenCodeZen.parseGatewayCatalog(root);
        assertEquals(Map.of("deepseek-v4.1-flash-free", "chat", "responses-free", "responses"), catalog);
    }

    @Test
    void pinnedCatalogCarriesFreeDeepSeekAndProtocols() {
        Map<String, String> catalog = OpenCodeZen.fallbackCatalog();
        assertEquals("chat", catalog.get("deepseek-v4.1-flash-free"));
        assertEquals("chat", catalog.get("deepseek-v4-flash-free"));
        assertEquals("chat", catalog.get("big-pickle"));
        assertEquals("responses", OpenCodeZen.protocolOf("grok-code"));
        assertEquals("responses", OpenCodeZen.protocolOf("muse-spark-1.3-contributor-free"));
        assertEquals("chat", OpenCodeZen.protocolOf("deepseek-v4.1-flash-free"));
    }

    @Test
    void openCodePresetIsAnonymousAndFixedToZen() throws Exception {
        ClientSettings settings = new ClientSettings();
        settings.ensureProvidersInitialized();
        assertFalse(settings.isOpenCodeFree(), "the default TokenNest profile is not the free tier");
        var profile = ClientSettings.ProviderProfile.createOpenCodeFree();
        settings.upsertProvider(profile, true);
        settings.validate();

        assertEquals(OpenCodeZen.PROVIDER_ID, settings.activeProviderId);
        assertTrue(settings.isOpenCodeFree());
        assertEquals(OpenCodeZen.BASE_URL, settings.baseUrl);
        assertEquals(OpenCodeZen.DEFAULT_MODEL, settings.model);
        assertEquals("", settings.clientId);

        var connection = new AiConnection(new LocalCredentials(dir));
        try {
            connection.enterUser("player-1", "", settings);
            assertTrue(connection.ready(), "anonymous Zen access needs no stored key");
        } finally {
            connection.logout();
        }
    }

    @Test
    void openCodePresetKeepsItsSourceAndStabilityContractAcrossReloads() {
        ClientSettings settings = new ClientSettings();
        settings.ensureProvidersInitialized();
        settings.upsertProvider(ClientSettings.ProviderProfile.createOpenCodeFree(), true);

        // The preset always resolves back to the documented anonymous source.
        var tampered = settings.activeProvider().copy();
        tampered.baseUrl = "https://example.invalid/v1";
        tampered.model = "";
        tampered.normalizeAndValidate();
        assertEquals(OpenCodeZen.BASE_URL, tampered.baseUrl, "the free tier keeps its published source");
        assertEquals(OpenCodeZen.DEFAULT_MODEL, tampered.model,
            "a blank model falls back to the free DeepSeek model the tier serves");

        // A stored profile that lost its model is repaired by the same normalisation.
        settings.model = "";
        settings.validate();
        assertEquals(OpenCodeZen.DEFAULT_MODEL, settings.activeProvider().model);
        assertTrue(settings.isOpenCodeFree());

        assertTrue(settings.activateProvider(ClientSettings.TOKENNEST_PROVIDER_ID));
        assertFalse(settings.isOpenCodeFree(), "switching away leaves the anonymous tier off");
    }
}

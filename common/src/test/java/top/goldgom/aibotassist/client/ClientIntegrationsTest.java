package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.lang.reflect.InvocationTargetException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientIntegrationsTest {
    @Test void queryJeiSchemaExposesExplicitBoundsAndRoleEnum() {
        var tools = new JsonArray();
        ClientIntegrations.append(tools,true);
        JsonObject queryJei = null;
        for (var el : tools) {
            var fn = el.getAsJsonObject().getAsJsonObject("function");
            if ("query_jei".equals(fn.get("name").getAsString())) {
                queryJei = fn;
                break;
            }
        }
        assertNotNull(queryJei);
        var props = queryJei.getAsJsonObject("parameters").getAsJsonObject("properties");
        assertEquals(1, props.getAsJsonObject("limit").get("minimum").getAsInt());
        assertEquals(8, props.getAsJsonObject("limit").get("maximum").getAsInt());
        assertEquals(0, props.getAsJsonObject("offset").get("minimum").getAsInt());
        var roles = props.getAsJsonObject("role").getAsJsonArray("enum");
        assertEquals(2, roles.size());
        assertEquals("output", roles.get(0).getAsString());
        assertEquals("input", roles.get(1).getAsString());
    }

    @Test void parseRecipeQueryArgsHandlesOversizedLimitJsonNullsAndBlankFields() {
        var oversized = JsonParser.parseString("""
            {"item":"create:crushed_raw_iron","role":null,"category":null,"offset":null,"limit":20}
            """).getAsJsonObject();
        var parsed = ClientIntegrations.parseRecipeQueryArgs(oversized);
        assertEquals("create:crushed_raw_iron", parsed.item());
        assertEquals("output", parsed.role());
        assertEquals("", parsed.category());
        assertEquals(0, parsed.offset());
        assertEquals(8, parsed.limit());

        var categoryOnly = JsonParser.parseString("""
            {"item":"   ","category":"create:crushing","role":"INPUT","offset":4,"limit":6}
            """).getAsJsonObject();
        var catParsed = ClientIntegrations.parseRecipeQueryArgs(categoryOnly);
        assertEquals("", catParsed.item());
        assertEquals("create:crushing", catParsed.category());
        assertEquals("input", catParsed.role());
        assertEquals(4, catParsed.offset());
        assertEquals(6, catParsed.limit());

        var unqualified = JsonParser.parseString("{\"item\":\"iron_ingot\"}").getAsJsonObject();
        assertEquals("minecraft:iron_ingot", ClientIntegrations.parseRecipeQueryArgs(unqualified).item());

        assertThrows(IllegalArgumentException.class, () ->
            ClientIntegrations.parseRecipeQueryArgs(JsonParser.parseString("{\"limit\":0}").getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () ->
            ClientIntegrations.parseRecipeQueryArgs(JsonParser.parseString("{\"offset\":-1}").getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () ->
            ClientIntegrations.parseRecipeQueryArgs(JsonParser.parseString("{\"role\":\"catalyst\"}").getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () ->
            ClientIntegrations.parseRecipeQueryArgs(JsonParser.parseString("{\"item\":\"create:crushing wheel\"}").getAsJsonObject()));
    }

    @Test void invocationTargetExceptionUnwrapsArgumentAndRuntimeFailuresInsteadOfMaskingAsApiIncompatibility() {
        var argWrapped = new InvocationTargetException(new IllegalArgumentException("limit_must_be_at_least_1"));
        var argResult = ClientIntegrations.classifyIntegrationFailure("query_jei", argWrapped);
        assertEquals("rejected", argResult.get("status").getAsString());
        assertEquals("limit_must_be_at_least_1", argResult.get("reason").getAsString());

        var runtimeWrapped = new InvocationTargetException(new UnsupportedOperationException("JsonNull"));
        var runtimeResult = ClientIntegrations.classifyIntegrationFailure("query_jei", runtimeWrapped);
        assertEquals("rejected", runtimeResult.get("status").getAsString());
        assertEquals("invalid_arguments_or_mod_data", runtimeResult.get("reason").getAsString());

        var linkageWrapped = new InvocationTargetException(new NoSuchMethodError("mezz.jei.api.Fake.missing()V"));
        var linkageResult = ClientIntegrations.classifyIntegrationFailure("query_jei", linkageWrapped);
        assertEquals("rejected", linkageResult.get("status").getAsString());
        assertEquals("可选模组API不兼容或尚未就绪；未修改模组数据", linkageResult.get("reason").getAsString());

        var missingClass = new ClassNotFoundException("xaero.common.XaeroMinimapSession");
        var xaeroResult = ClientIntegrations.classifyIntegrationFailure("read_xaero_map", missingClass);
        assertEquals("可选模组API不兼容或尚未就绪；请核对地图模组版本与当前地图", xaeroResult.get("reason").getAsString());
    }

    @Test void summarizeToolArgsSupportsBothItemAndCategoryForQueryJei() {
        assertEquals("create:crushed_raw_iron",
            AgentChatState.summarizeToolArgs("query_jei", JsonParser.parseString("{\"item\":\"create:crushed_raw_iron\"}").getAsJsonObject()));
        assertEquals("create:crushing",
            AgentChatState.summarizeToolArgs("query_jei", JsonParser.parseString("{\"category\":\"create:crushing\"}").getAsJsonObject()));
        assertEquals("",
            AgentChatState.summarizeToolArgs("query_jei", new JsonObject()));
    }
}

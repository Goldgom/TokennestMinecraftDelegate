package top.goldgom.aibotassist.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import top.goldgom.aibotassist.AIBotAssist;

class MultiProviderSettingsTest {
    @TempDir Path dir;

    @Test
    void migratesLegacyCustomEndpointWhileKeepingTokenNestProfile() {
        String legacyJson = """
            {"name":"AI","baseUrl":"https://api.deepseek.com/v1/chat/completions","model":"deepseek-chat","modelProtocol":"chat","reasoningEffort":"high","proxy":"http://127.0.0.1:7890"}
            """;
        ClientSettings loaded = AIBotAssist.JSON.fromJson(legacyJson, ClientSettings.class);
        loaded.ensureProvidersInitialized();
        loaded.applyActiveProviderToTopLevel();
        loaded.validate();

        assertEquals(2, loaded.providers.size());
        assertNotNull(loaded.findProvider(ClientSettings.TOKENNEST_PROVIDER_ID));
        ClientSettings.ProviderProfile active = loaded.activeProvider();
        assertFalse(active.isTokenNest());
        assertEquals("DeepSeek", active.label);
        assertEquals("https://api.deepseek.com/v1", active.baseUrl);
        assertEquals("https://api.deepseek.com/v1", loaded.baseUrl);
        assertEquals("deepseek-chat", loaded.model);
        assertEquals("chat", loaded.modelProtocol);
        assertEquals("high", loaded.reasoningEffort);
        assertEquals("http://127.0.0.1:7890", loaded.proxy);
    }

    @Test
    void supportsMultipleCustomProvidersSwitchingModelSyncAndDeletion() {
        ClientSettings s = new ClientSettings();
        s.ensureProvidersInitialized();
        assertEquals(1, s.providers.size());
        assertEquals("TokenNest", s.activeProvider().label);

        var deepseek = ClientSettings.ProviderProfile.createCustom(null, "", "https://api.deepseek.com/v1", "deepseek-reasoner");
        deepseek.modelProtocol = "chat";
        s.upsertProvider(deepseek, true);

        var openrouterMain = ClientSettings.ProviderProfile.createCustom(null, "OpenRouter 主号", "https://openrouter.ai/api/v1", "anthropic/claude-sonnet-4.5");
        openrouterMain.proxy = "http://127.0.0.1:7890";
        s.upsertProvider(openrouterMain, false);

        var openrouterSub = ClientSettings.ProviderProfile.createCustom(null, "OpenRouter 备用", "https://openrouter.ai/api/v1", "google/gemini-2.5-pro");
        s.upsertProvider(openrouterSub, true);

        s.validate();
        assertEquals(4, s.providers.size());
        assertEquals(openrouterSub.id, s.activeProviderId);
        assertEquals("google/gemini-2.5-pro", s.model);
        assertEquals("", s.proxy);

        // Switch to OpenRouter Main and verify per-provider proxy & model swap atomically
        assertTrue(s.activateProvider(openrouterMain.id));
        assertEquals("anthropic/claude-sonnet-4.5", s.model);
        assertEquals("http://127.0.0.1:7890", s.proxy);

        // Auto-discovered model updates active provider profile cleanly
        s.model = "openai/gpt-5";
        s.syncTopLevelToActiveProvider();
        assertEquals("openai/gpt-5", s.findProvider(openrouterMain.id).model);

        // Built-in TokenNest cannot be deleted; deleting active custom provider falls back cleanly
        assertFalse(s.removeProvider(ClientSettings.TOKENNEST_PROVIDER_ID));
        assertTrue(s.removeProvider(openrouterMain.id));
        assertNotEquals(openrouterMain.id, s.activeProviderId);
        assertEquals(3, s.providers.size());
    }

    @Test
    void isolatesEncryptedCredentialsAcrossProvidersEvenOnSameBaseUrlAndMigratesLegacyEndpointKey() throws Exception {
        LocalCredentials store = new LocalCredentials(dir);
        AiConnection conn = new AiConnection(store);

        // Pre-existing legacy endpoint-only API key before multi-provider profiles
        String legacyScope = LocalCredentials.scope("user:player-1|endpoint:https://api.deepseek.com/v1|client:");
        store.save(legacyScope, new LocalCredentials.Secret("legacy-ds-key", "", "", 0L, "https://api.deepseek.com/v1", ""));

        ClientSettings s = new ClientSettings();
        s.ensureProvidersInitialized();
        var migratedDs = ClientSettings.ProviderProfile.createCustom("custom-migrated", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat");
        s.upsertProvider(migratedDs, true);

        try {
            assertEquals(AiConnection.SavedAuthKind.API_KEY, conn.inspectSavedAuth("player-1", migratedDs));
            conn.enterUser("player-1", "", s);
            assertTrue(conn.ready());

            // Two distinct custom providers sharing the exact same OpenRouter base URL keep separate keys
            var or1 = ClientSettings.ProviderProfile.createCustom("custom-or1", "OR-1", "https://openrouter.ai/api/v1", "m1");
            var or2 = ClientSettings.ProviderProfile.createCustom("custom-or2", "OR-2", "https://openrouter.ai/api/v1", "m2");
            s.upsertProvider(or1, false);
            s.upsertProvider(or2, false);

            conn.saveProviderApiKey("player-1", or1, "sk-or-account-one");
            conn.saveProviderApiKey("player-1", or2, "sk-or-account-two");

            assertEquals(AiConnection.SavedAuthKind.API_KEY, conn.inspectSavedAuth("player-1", or1));
            assertEquals(AiConnection.SavedAuthKind.API_KEY, conn.inspectSavedAuth("player-1", or2));
            assertEquals(AiConnection.SavedAuthKind.NONE, conn.inspectSavedAuth("player-2", or1));

            // Deleting or1's key leaves or2 intact
            conn.deleteProviderCredentials("player-1", or1);
            assertEquals(AiConnection.SavedAuthKind.NONE, conn.inspectSavedAuth("player-1", or1));
            assertEquals(AiConnection.SavedAuthKind.API_KEY, conn.inspectSavedAuth("player-1", or2));

            s.activateProvider(or2.id);
            conn.enterUser("player-1", "", s);
            assertTrue(conn.ready());

            s.activateProvider(or1.id);
            conn.enterUser("player-1", "", s);
            assertFalse(conn.ready());
        } finally {
            conn.logout();
        }
    }

    @Test
    void allowsLocalhostHttpForLocalModelsWhileRejectingRemoteCleartextHttp() {
        assertDoesNotThrow(() -> AiConnection.endpoint("http://127.0.0.1:11434/v1"));
        assertDoesNotThrow(() -> AiConnection.endpoint("http://localhost:1234/v1"));
        assertDoesNotThrow(() -> AiConnection.endpoint("https://api.openai.com/v1"));
        assertThrows(IllegalArgumentException.class, () -> AiConnection.endpoint("http://api.openai.com/v1"));
        assertThrows(IllegalArgumentException.class, () -> AiConnection.endpoint("https://user:pass@api.openai.com/v1"));
    }
}

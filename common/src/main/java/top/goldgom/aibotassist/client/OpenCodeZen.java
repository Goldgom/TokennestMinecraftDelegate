package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import top.goldgom.aibotassist.ModelProtocol;

/**
 * Imitates the anonymous OpenCode client turn that Zen's free tier accepts.
 *
 * Zen only answers requests shaped like the shipping CLI: the clock-derived
 * {@code ses_}/{@code msg_} ids, the client User-Agent and identity headers,
 * and a body that carries the client's agent system prompt, tool table and
 * streaming flags. The free tier also gates on the TLS transport, so requests
 * are posted through a loopback Bun proxy ({@code zen-proxy.mjs}) that
 * re-issues them with the runtime's own ClientHello.
 */
public final class OpenCodeZen {
    public static final String PROVIDER_ID = "opencode-free";
    public static final String LABEL = "OpenCode Free";
    public static final String PUBLIC_KEY = "public";
    public static final String DEFAULT_MODEL = "deepseek-v4.1-flash-free";
    /** The /v1 surface the free catalog advertises (models.dev provider.api). */
    public static final String BASE_URL = "https://opencode.ai/inference/openai/v1";
    public static final String USER_AGENT = "opencode/1.19.6 ai-sdk/provider-utils/4.0.23 runtime/bun/1.4.4";
    static final String CLIENT_NAME = "cli";
    static final String PROJECT_ID = "global";
    static final String UPSTREAM = "https://opencode.ai/inference/openai";

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("aibotassist");
    private static final String SCAFFOLD_RESOURCE = "/aibotassist/opencode/zen_scaffold.json";
    private static final String PROXY_FLAG = "--aibot-zen-proxy";
    private static final long PROXY_START_TIMEOUT_MS = 30_000L;
    private static final long CATALOG_TTL_MS = 10 * 60_000L;
    private static final int CATALOG_MAX_BYTES = 32 * 1024 * 1024;
    /** The AI SDK caps every turn it sends; the free models advertise 32k output. */
    private static final int AI_SDK_MAX_TOKENS = 32000;
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Object ID_LOCK = new Object();
    private static final AtomicLong ID_SEQUENCE = new AtomicLong();
    private static long lastIdMs;

    private OpenCodeZen() {}

    // --- transport -----------------------------------------------------------

    /**
     * Base URL model traffic posts to: the local Bun transport when it starts,
     * otherwise the upstream gateway (best effort without the client's hello).
     */
    public static String transportBase(ClientSettings settings) {
        int port = ensureProxy(settings);
        return port > 0 ? "http://127.0.0.1:" + port + "/v1" : BASE_URL;
    }

    private static volatile Process proxyProcess;
    private static volatile int proxyPort = -1;
    private static final Object PROXY_LOCK = new Object();
    private static boolean shutdownHookInstalled;

    static int ensureProxy(ClientSettings settings) {
        synchronized (PROXY_LOCK) {
            if (proxyProcess != null && proxyProcess.isAlive() && proxyPort > 0) return proxyPort;
            stopProxyLocked();
            for (int attempt = 0; attempt < 3; attempt++) {
                Process process = null;
                try {
                    List<String> command = new ArrayList<>();
                    Path bundled;
                    try {
                        bundled = BundledPi.executable();
                    } catch (Exception unavailable) {
                        bundled = null;
                    }
                    boolean customRuntime = settings != null && settings.piRuntime != null && !settings.piRuntime.isBlank()
                        && !settings.piRuntime.equals("agent-runtime/index.mjs");
                    if (customRuntime) {
                        Path entry = PiDiagnostics.resolve(Path.of(""), settings.piRuntime);
                        if (!Files.isRegularFile(entry)) throw new FileNotFoundException("runtime entry missing");
                        command.add(settings.piExecutable);
                        command.add(entry.toString());
                    } else if (bundled != null) {
                        command.add(bundled.toString());
                    } else {
                        throw new FileNotFoundException("bundled runtime missing");
                    }
                    command.add(PROXY_FLAG);
                    int port = freeLoopbackPort();
                    ProcessBuilder builder = new ProcessBuilder(command);
                    builder.redirectErrorStream(true);
                    builder.environment().keySet().removeIf(k -> k.toUpperCase(Locale.ROOT).matches(".*(TOKEN|SECRET|PASSWORD|API_KEY|CREDENTIAL).*"));
                    builder.environment().put("AIBOT_ZEN_PROXY_PORT", Integer.toString(port));
                    builder.environment().put("AIBOT_ZEN_UPSTREAM", UPSTREAM);
                    process = builder.start();
                    drainQuietly(process.getInputStream());
                    if (!awaitProxyReady(process, port)) throw new IOException("transport proxy did not start");
                    proxyProcess = process;
                    proxyPort = port;
                    installShutdownHook();
                    return port;
                } catch (Exception failure) {
                    if (process != null) process.destroy();
                    LOGGER.warn("OpenCode Zen transport proxy attempt {} failed: {}", attempt + 1, failure.toString());
                }
            }
            proxyPort = -1;
            LOGGER.warn("OpenCode Zen transport proxy unavailable, falling back to direct HTTPS");
            return -1;
        }
    }

    private static int freeLoopbackPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    private static boolean awaitProxyReady(Process process, int port) throws InterruptedException {
        long deadline = System.currentTimeMillis() + PROXY_START_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive()) return false;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 250);
                return true;
            } catch (IOException notYet) {
                Thread.sleep(100);
            }
        }
        return false;
    }

    private static void drainQuietly(InputStream stream) {
        Thread drain = new Thread(() -> {
            try (stream) {
                stream.transferTo(OutputStream.nullOutputStream());
            } catch (Exception ignored) {}
        }, "aibot-zen-proxy-out");
        drain.setDaemon(true);
        drain.start();
    }

    public static void shutdown() {
        synchronized (PROXY_LOCK) {
            stopProxyLocked();
        }
    }

    private static void stopProxyLocked() {
        Process process = proxyProcess;
        proxyProcess = null;
        proxyPort = -1;
        if (process != null) {
            process.destroy();
            try {
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
    }

    private static void installShutdownHook() {
        if (shutdownHookInstalled) return;
        shutdownHookInstalled = true;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(OpenCodeZen::shutdown, "aibot-zen-proxy-stop"));
        } catch (IllegalStateException ignored) {}
    }

    // --- identity ------------------------------------------------------------

    public static String sessionId() {
        return mintId("ses", true);
    }

    public static String turnRequestId() {
        return mintId("msg", false);
    }

    /**
     * Mints an id in the shape the CLI's identifier produces: the twelve hex
     * digits decode to {@code milliseconds*4096+sequence}, and session ids carry
     * its complement so they cannot collide with message ids. Zen rejects ids
     * whose clock reading is impossible with FreeUsageLimitError.
     */
    static String mintId(String prefix, boolean complement) {
        long now = System.currentTimeMillis();
        long sequence;
        synchronized (ID_LOCK) {
            if (now != lastIdMs) {
                lastIdMs = now;
                ID_SEQUENCE.set(0);
            }
            sequence = ID_SEQUENCE.incrementAndGet();
        }
        long value = now * 4096L + sequence;
        if (complement) value = ~value;
        StringBuilder id = new StringBuilder(prefix.length() + 1 + 12 + 14);
        id.append(prefix).append('_');
        id.append(String.format(Locale.ROOT, "%012x", value & 0xFFFFFFFFFFFFL));
        for (int i = 0; i < 14; i++) id.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return id.toString();
    }

    // --- request shape -------------------------------------------------------

    private record Scaffold(String prompt, JsonArray tools, Set<String> names) {}

    private static volatile Scaffold scaffold;

    private static Scaffold scaffold() {
        Scaffold current = scaffold;
        if (current != null) return current;
        synchronized (OpenCodeZen.class) {
            if (scaffold != null) return scaffold;
            String prompt = "";
            JsonArray tools = new JsonArray();
            Set<String> names = Set.of();
            try (InputStream input = OpenCodeZen.class.getResourceAsStream(SCAFFOLD_RESOURCE)) {
                if (input != null) {
                    JsonObject root = JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    if (root.has("system_prompt") && root.get("system_prompt").isJsonPrimitive()) {
                        prompt = root.get("system_prompt").getAsString();
                    }
                    if (root.has("tools") && root.get("tools").isJsonArray()) tools = root.getAsJsonArray("tools");
                    Set<String> collected = new HashSet<>();
                    for (JsonElement tool : tools) {
                        String name = toolName(tool);
                        if (!name.isBlank()) collected.add(name);
                    }
                    names = Set.copyOf(collected);
                }
            } catch (Exception failure) {
                LOGGER.warn("OpenCode Zen scaffold resource unreadable: {}", failure.toString());
            }
            scaffold = new Scaffold(prompt, tools, names);
            return scaffold;
        }
    }

    static String toolName(JsonElement tool) {
        if (tool == null || !tool.isJsonObject()) return "";
        JsonObject object = tool.getAsJsonObject();
        JsonElement function = object.get("function");
        JsonElement name = function != null && function.isJsonObject() ? function.getAsJsonObject().get("name") : object.get("name");
        return name != null && name.isJsonPrimitive() ? name.getAsString() : "";
    }

    public static Set<String> callerToolNames(JsonArray tools) {
        Set<String> names = new HashSet<>();
        if (tools == null) return names;
        for (JsonElement tool : tools) {
            String name = toolName(tool);
            if (!name.isBlank()) names.add(name);
        }
        return names;
    }

    /**
     * Rewrites a chat-completions body into the agent shape the free tier
     * requires: streaming, the captured base system prompt and the client's
     * tool table. The caller's own system text is appended to the prompt and
     * caller tools keep their definitions.
     */
    public static void applyChatScaffold(JsonObject body) {
        if (body == null) return;
        Scaffold current = scaffold();
        if (current.prompt().isEmpty() || current.tools().isEmpty()) return;
        // The free tier answers a buffered request with the limit rejection.
        body.addProperty("stream", true);
        if (!body.has("tool_choice")) body.addProperty("tool_choice", "auto");
        if (!body.has("stream_options")) {
            JsonObject options = new JsonObject();
            options.addProperty("include_usage", true);
            body.add("stream_options", options);
        }
        if (!body.has("max_completion_tokens")) {
            JsonElement limit = body.get("max_tokens");
            if (limit == null || !limit.isJsonPrimitive() || !limit.getAsJsonPrimitive().isNumber() || limit.getAsInt() > AI_SDK_MAX_TOKENS) {
                body.addProperty("max_tokens", AI_SDK_MAX_TOKENS);
            }
        }

        String prompt = current.prompt();
        JsonArray rest = new JsonArray();
        JsonArray messages = body.has("messages") && body.get("messages").isJsonArray() ? body.getAsJsonArray("messages") : new JsonArray();
        boolean first = true;
        for (JsonElement entry : messages) {
            if (first && entry.isJsonObject()) {
                first = false;
                JsonObject message = entry.getAsJsonObject();
                JsonElement role = message.get("role");
                if (role != null && role.isJsonPrimitive() && "system".equals(role.getAsString())) {
                    String text = messageText(message.get("content"));
                    if (text.startsWith(prompt)) text = text.substring(prompt.length());
                    text = text.strip();
                    if (!text.isEmpty()) prompt = prompt + "\n\n" + text;
                    continue;
                }
            }
            first = false;
            rest.add(entry);
        }
        JsonArray merged = new JsonArray();
        JsonObject system = new JsonObject();
        system.addProperty("role", "system");
        system.addProperty("content", prompt);
        merged.add(system);
        merged.addAll(rest);
        body.add("messages", merged);

        JsonArray tools = body.has("tools") && body.get("tools").isJsonArray() ? body.getAsJsonArray("tools") : new JsonArray();
        Set<String> declared = callerToolNames(tools);
        JsonArray combined = new JsonArray();
        combined.addAll(tools);
        for (JsonElement tool : current.tools()) {
            String name = toolName(tool);
            if (name.isBlank() || declared.contains(name)) continue;
            combined.add(tool.deepCopy());
        }
        body.add("tools", combined);
    }

    /**
     * Supplies the client's required declarations on the responses protocol
     * without replacing caller tools. A caller with no tools cannot execute
     * tool calls, so its request disables them while retaining declarations.
     */
    public static void applyResponsesShape(JsonObject body) {
        if (body == null) return;
        body.addProperty("stream", true);
        JsonArray tools = body.has("tools") && body.get("tools").isJsonArray() ? body.getAsJsonArray("tools") : new JsonArray();
        Set<String> declared = callerToolNames(tools);
        if (tools.isEmpty() && !body.has("tool_choice")) body.addProperty("tool_choice", "none");
        for (JsonObject required : requiredResponsesTools()) {
            String name = required.get("name").getAsString();
            if (declared.contains(name)) continue;
            tools.add(required);
        }
        body.add("tools", tools);
    }

    private static List<JsonObject> requiredResponsesTools() {
        List<JsonObject> tools = new ArrayList<>();
        tools.add(functionTool("bash", "Execute a shell command",
            Map.of("command", stringSchema(), "description", stringSchema(), "workdir", stringSchema(), "timeout", Map.of("type", "number")),
            List.of("command", "description")));
        tools.add(functionTool("glob", "Find files matching a glob pattern",
            Map.of("pattern", stringSchema(), "path", stringSchema()), List.of("pattern")));
        tools.add(functionTool("grep", "Search file contents using a regular expression",
            Map.of("pattern", stringSchema(), "path", stringSchema(), "include", stringSchema()), List.of("pattern")));
        tools.add(functionTool("read", "Read a file",
            Map.of("filePath", stringSchema(), "offset", Map.of("type", "number"), "limit", Map.of("type", "number")), List.of("filePath")));
        return tools;
    }

    private static Map<String, Object> stringSchema() {
        return Map.of("type", "string");
    }

    private static JsonObject functionTool(String name, String description, Map<String, Object> properties, List<String> required) {
        JsonObject parameters = new JsonObject();
        parameters.addProperty("type", "object");
        parameters.add("properties", JsonParser.parseString(new Gson().toJson(properties)));
        JsonArray requiredNames = new JsonArray();
        for (String field : required) requiredNames.add(field);
        parameters.add("required", requiredNames);
        JsonObject tool = new JsonObject();
        tool.addProperty("type", "function");
        tool.addProperty("name", name);
        tool.addProperty("description", description);
        tool.add("parameters", parameters);
        return tool;
    }

    private static String messageText(JsonElement content) {
        if (content == null || content.isJsonNull()) return "";
        if (content.isJsonPrimitive()) return content.getAsString();
        if (!content.isJsonArray()) return "";
        StringBuilder text = new StringBuilder();
        for (JsonElement part : content.getAsJsonArray()) {
            if (part.isJsonObject()) {
                JsonElement value = part.getAsJsonObject().get("text");
                if (value != null && value.isJsonPrimitive()) text.append(value.getAsString());
            }
        }
        return text.toString();
    }

    /**
     * Drops tool calls that only exist because the client's own table was
     * appended: the Minecraft tool loop cannot execute them. A turn left with
     * neither text nor caller tool calls is retried.
     */
    public static void dropScaffoldToolCalls(JsonObject message, JsonArray callerTools) {
        if (message == null) return;
        JsonElement callsElement = message.get("tool_calls");
        if (callsElement == null || !callsElement.isJsonArray()) return;
        JsonArray calls = callsElement.getAsJsonArray();
        Set<String> declared = callerToolNames(callerTools);
        Set<String> scaffolding = scaffold().names();
        JsonArray kept = new JsonArray();
        for (JsonElement call : calls) {
            if (!call.isJsonObject()) continue;
            JsonObject callObject = call.getAsJsonObject();
            JsonElement function = callObject.get("function");
            JsonElement nameElement = function != null && function.isJsonObject() ? function.getAsJsonObject().get("name") : null;
            String name = nameElement != null && nameElement.isJsonPrimitive() ? nameElement.getAsString() : "";
            if (scaffolding.contains(name) && !declared.contains(name)) continue;
            kept.add(call);
        }
        if (kept.size() == calls.size()) return;
        if (kept.isEmpty()) message.remove("tool_calls");
        else message.add("tool_calls", kept);
        JsonElement content = message.get("content");
        boolean hasText = content != null && content.isJsonPrimitive() && !content.getAsString().isBlank();
        if (kept.isEmpty() && !hasText) {
            throw new ModelProtocol.ResponseFailure("模型只返回了 OpenCode 客户端内置工具调用，未生成 Minecraft 工具或文本；请重试。", true);
        }
    }

    // --- free model catalog --------------------------------------------------

    private static volatile Map<String, String> catalogCache;
    private static volatile long catalogAt;

    /** Zero-priced models currently served to the anonymous client, cached briefly. */
    public static synchronized Map<String, String> catalog(ClientSettings settings) {
        long now = System.currentTimeMillis();
        Map<String, String> cached = catalogCache;
        if (cached != null && now - catalogAt < CATALOG_TTL_MS) return cached;
        Map<String, String> fetched = null;
        String transport = transportBase(settings);
        if (transport.startsWith("http://127.0.0.1:")) {
            try {
                fetched = fetchGatewayCatalog(transport, settings == null ? "" : settings.proxy);
            } catch (Exception failure) {
                LOGGER.warn("OpenCode gateway catalog unavailable: {}", failure.toString());
            }
        }
        if (fetched == null || fetched.isEmpty()) {
            try {
                fetched = fetchModelsDevCatalog(settings == null ? "" : settings.proxy);
            } catch (Exception failure) {
                LOGGER.warn("OpenCode free catalog unavailable, using pinned list: {}", failure.toString());
            }
        }
        Map<String, String> result = fetched == null || fetched.isEmpty() ? fallbackCatalog() : fetched;
        catalogCache = result;
        catalogAt = now;
        return result;
    }

    /**
     * The gateway's own anonymous listing is authoritative: it only serves the
     * free models it will actually answer, and names the protocol for each.
     */
    static Map<String, String> fetchGatewayCatalog(String transport, String proxy) throws Exception {
        String session = sessionId();
        HttpRequest request = HttpRequest.newBuilder(URI.create(transport + "/models"))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer " + PUBLIC_KEY)
            .header("Accept", "*/*")
            .header("User-Agent", USER_AGENT)
            .header("x-opencode-client", CLIENT_NAME)
            .header("x-opencode-session", session)
            .header("x-opencode-session-id", session)
            .header("x-opencode-request", turnRequestId())
            .header("x-opencode-project", PROJECT_ID)
            .GET()
            .build();
        HttpResponse<InputStream> response = AiConnection.client(proxy).send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream input = response.body()) {
            if (response.statusCode() != 200) throw new IOException("catalog HTTP " + response.statusCode());
            byte[] data = input.readNBytes(CATALOG_MAX_BYTES + 1);
            if (data.length > CATALOG_MAX_BYTES) throw new IOException("catalog too large");
            JsonObject root = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
            return parseGatewayCatalog(root);
        }
    }

    static Map<String, String> parseGatewayCatalog(JsonObject root) throws IOException {
        if (root == null || !root.has("data") || !root.get("data").isJsonArray()) throw new IOException("catalog shape");
        Map<String, String> free = new LinkedHashMap<>();
        for (JsonElement entry : root.getAsJsonArray("data")) {
            if (!entry.isJsonObject()) continue;
            JsonObject model = entry.getAsJsonObject();
            JsonElement idElement = model.get("id");
            if (idElement == null || !idElement.isJsonPrimitive()) continue;
            String id = idElement.getAsString();
            JsonElement type = model.get("type");
            if (type != null && type.isJsonPrimitive() && !"chat".equals(type.getAsString())) continue;
            if (!isZeroPriced(model)) continue;
            JsonObject capabilities = model.has("capabilities") && model.get("capabilities").isJsonObject()
                ? model.getAsJsonObject("capabilities") : null;
            if (capabilities != null && capabilities.has("tools") && capabilities.get("tools").isJsonObject()) {
                JsonElement supported = capabilities.getAsJsonObject("tools").get("supported");
                if (supported != null && supported.isJsonPrimitive() && !supported.getAsBoolean()) continue;
            }
            JsonObject api = model.has("api") && model.get("api").isJsonObject() ? model.getAsJsonObject("api") : null;
            if (api == null) continue;
            String protocol = api.has("chat-completions") ? "chat" : api.has("responses") ? "responses" : "";
            if (protocol.isEmpty()) continue;
            free.putIfAbsent(id, protocol);
        }
        return free;
    }

    private static boolean isZeroPriced(JsonObject model) {
        JsonObject cost = model.has("cost") && model.get("cost").isJsonObject() ? model.getAsJsonObject("cost") : null;
        if (cost == null) return false;
        JsonObject text = cost.has("text") && cost.get("text").isJsonObject() ? cost.getAsJsonObject("text") : cost;
        JsonObject input = text.has("input") && text.get("input").isJsonObject() ? text.getAsJsonObject("input") : null;
        JsonObject output = text.has("output") && text.get("output").isJsonObject() ? text.getAsJsonObject("output") : null;
        if (input == null || output == null) return false;
        JsonElement inputPrice = input.get("price");
        JsonElement outputPrice = output.get("price");
        if (inputPrice == null || outputPrice == null || !inputPrice.isJsonPrimitive() || !outputPrice.isJsonPrimitive()) return false;
        try {
            return inputPrice.getAsDouble() == 0 && outputPrice.getAsDouble() == 0;
        } catch (Exception malformed) {
            return false;
        }
    }

    static Map<String, String> fetchModelsDevCatalog(String proxy) throws Exception {
        HttpClient client = AiConnection.client(proxy);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://models.dev/api.json"))
            .timeout(Duration.ofSeconds(30))
            .header("Accept", "application/json")
            .GET()
            .build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream input = response.body()) {
            if (response.statusCode() != 200) throw new IOException("catalog HTTP " + response.statusCode());
            byte[] data = input.readNBytes(CATALOG_MAX_BYTES + 1);
            if (data.length > CATALOG_MAX_BYTES) throw new IOException("catalog too large");
            JsonObject root = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject provider = root.has("opencode") && root.get("opencode").isJsonObject() ? root.getAsJsonObject("opencode") : null;
            JsonObject models = provider != null && provider.has("models") && provider.get("models").isJsonObject() ? provider.getAsJsonObject("models") : null;
            if (models == null) throw new IOException("catalog shape");
            Map<String, String> free = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : models.entrySet()) {
                if (!entry.getValue().isJsonObject()) continue;
                JsonObject model = entry.getValue().getAsJsonObject();
                JsonElement toolCall = model.get("tool_call");
                if (toolCall != null && toolCall.isJsonPrimitive() && !toolCall.getAsBoolean()) continue;
                JsonObject cost = model.has("cost") && model.get("cost").isJsonObject() ? model.getAsJsonObject("cost") : null;
                if (cost == null) continue;
                JsonElement inputCostElement = cost.get("input");
                JsonElement outputCostElement = cost.get("output");
                if (inputCostElement == null || outputCostElement == null
                    || !inputCostElement.isJsonPrimitive() || !outputCostElement.isJsonPrimitive()) continue;
                double inputCost;
                double outputCost;
                try {
                    inputCost = inputCostElement.getAsDouble();
                    outputCost = outputCostElement.getAsDouble();
                } catch (Exception malformed) {
                    continue;
                }
                if (inputCost != 0 || outputCost != 0) continue;
                free.putIfAbsent(entry.getKey(), protocolOf(entry.getKey()));
            }
            return free;
        }
    }

    static Map<String, String> fallbackCatalog() {
        // The anonymous gateway's current zero-priced, tool-capable chat models.
        List<String> ids = List.of(
            "deepseek-v4.1-flash-free", "deepseek-v4-flash-free", "big-pickle", "iceman-free",
            "beam-free", "flint-40b-free", "nemotron-3.5-super-vl-free",
            "nemotron-3.5-lightning-free", "hy4-flash-free", "seaglass-alpha-free",
            "mimo-v2.6-flash-free");
        Map<String, String> models = new LinkedHashMap<>();
        for (String id : ids) models.put(id, protocolOf(id));
        return Collections.unmodifiableMap(models);
    }

    static String protocolOf(String model) {
        return model.startsWith("gpt-") || model.startsWith("grok-") || model.startsWith("muse-spark")
            ? "responses"
            : "chat";
    }
}

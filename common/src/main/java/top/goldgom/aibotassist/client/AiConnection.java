package top.goldgom.aibotassist.client;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import top.goldgom.aibotassist.ModelProtocol;
import top.goldgom.aibotassist.ModelResponseReader;
import top.goldgom.aibotassist.ModelRetry;

/** Secrets remain client-local and are never logged or sent to Minecraft/Pi. */
public final class AiConnection {
    public static final String NEST = TokenNestOAuth.ISSUER;
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("aibotassist");
    private static final long MODEL_STREAM_HEADER_TIMEOUT_MS = 120_000L;
    private static final long MODEL_NON_STREAM_HEADER_TIMEOUT_MS = 600_000L;
    private static final long MODEL_SOCKET_DEAD_TIMEOUT_MS = 60_000L;
    private static final int FALLBACK_MAX_OUTPUT_TOKENS = 16384;
    private static final String THINKING_LIMIT_RECOVERY_NUDGE =
        "[系统恢复提示：上一轮深度思考耗尽了单轮输出 token 上限仍未生成动作。切勿在单轮思考中穷举所有子系统的全部走线坐标；请立即先输出第 1 个独立子模块（例如先建造显示屏本体或基础底座并确定标准接口坐标）的工具调用，后续子模块在下一轮分阶段连接。]";
    private static final Set<String> NO_REASONING_MODELS = ConcurrentHashMap.newKeySet();
    private static final Set<String> CAPPED_OUTPUT_MODELS = ConcurrentHashMap.newKeySet();
    @FunctionalInterface public interface LivenessListener { void onAlive(int pings, long realDataBytes); }
    private static final ExecutorService STREAM_READERS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "aibot-http-stream");
        t.setDaemon(true);
        return t;
    });
    private static final ConcurrentHashMap<String, HttpClient> CLIENTS = new ConcurrentHashMap<>();
    public record ProbeResult(long latencyMs, int modelCount, String activeModel, String protocol, boolean catalogSupported) {}
    public enum SavedAuthKind { NONE, OAUTH, API_KEY }
    private volatile String apiKey = "", access = "", refresh = "";
    private volatile long expires;
    private volatile boolean publicProvider;
    private volatile HttpServer callback;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "aibot-oauth-timeout"); t.setDaemon(true); return t; });
    private String scope, boundEndpoint="",boundClientId="";
    private long sessionVersion;
    private volatile Map<String,String> modelTypes=Map.of();
    private volatile String catalogKey="";
    private static String catalogKey(ClientSettings s){return s.baseUrl+"|"+s.group+"|"+s.modelProtocol;}
    public String modelType(ClientSettings s,String id){return catalogKey(s).equals(catalogKey)?modelTypes.getOrDefault(id,"chat"):"chat";}
    private final LocalCredentials store;
    @FunctionalInterface interface TokenRequest { JsonObject request(ClientSettings settings,String form) throws Exception; }
    @FunctionalInterface interface ApiRequest { JsonObject request(ClientSettings settings,String token,String path,JsonObject body) throws Exception; }
    @FunctionalInterface interface CancellableApiRequest { JsonObject request(ClientSettings settings,String token,String path,JsonObject body,boolean allowStream,LivenessListener liveness,BooleanSupplier cancelled) throws Exception; }
    private final TokenRequest tokenRequest;
    private final ApiRequest apiRequest;
    private final CancellableApiRequest cancellableApiRequest;
    public AiConnection() { this(new LocalCredentials(dev.architectury.platform.Platform.getConfigFolder().resolve("aibotassist/private"))); }
    AiConnection(LocalCredentials store) { this(store,AiConnection::requestTokens,AiConnection::requestApi,AiConnection::requestApiCancellable); }
    AiConnection(LocalCredentials store,TokenRequest tokenRequest) { this(store,tokenRequest,AiConnection::requestApi,AiConnection::requestApiCancellable); }
    AiConnection(LocalCredentials store,TokenRequest tokenRequest,ApiRequest apiRequest) {
        this(store,tokenRequest,apiRequest,(s,t,p,b,allowStream,liveness,cancelled)->{
            if(cancelled.getAsBoolean())throw new InterruptedException("请求已取消");
            return apiRequest.request(s,t,p,b);
        });
    }
    AiConnection(LocalCredentials store,TokenRequest tokenRequest,ApiRequest apiRequest,CancellableApiRequest cancellableApiRequest) {
        this.store=store;this.tokenRequest=tokenRequest;this.apiRequest=apiRequest;this.cancellableApiRequest=cancellableApiRequest;
    }
    public static String userCredentialIdentity(String userIdentity, String providerId, String baseUrl, String clientId) {
        String normalizedUrl = normalizeBaseUrl(baseUrl);
        String cid = clientId == null ? "" : clientId;
        if (providerId == null || providerId.isBlank() || ClientSettings.TOKENNEST_PROVIDER_ID.equals(providerId)) {
            return "user:" + userIdentity + "|endpoint:" + normalizedUrl + "|client:" + cid;
        }
        return "user:" + userIdentity + "|provider:" + providerId + "|endpoint:" + normalizedUrl + "|client:" + cid;
    }
    public synchronized void enter(String identity,ClientSettings settings) {
        enterScope(LocalCredentials.scope(identity),settings,null,null);
    }
    /** Loads one player's durable login, migrating a legacy world-scoped or endpoint-only record when available. */
    public synchronized void enterUser(String userIdentity,String legacyIdentity,ClientSettings settings) {
        String identity = userCredentialIdentity(userIdentity, settings.activeProviderId, settings.baseUrl, settings.clientId);
        String endpointFallback = "user:" + userIdentity + "|endpoint:" + normalizeBaseUrl(settings.baseUrl) + "|client:" + (settings.clientId == null ? "" : settings.clientId);
        enterScope(LocalCredentials.scope(identity), settings, legacyIdentity,
            identity.equals(endpointFallback) ? null : endpointFallback);
    }
    private void enterScope(String targetScope,ClientSettings settings,String legacyIdentity,String fallbackUserIdentity) {
        logout();scope=targetScope;boundEndpoint=settings.baseUrl;boundClientId=settings.clientId;
        publicProvider=settings.isOpenCodeFree();
        try {
            var saved=store.load(scope);
            if(saved==null&&fallbackUserIdentity!=null&&!fallbackUserIdentity.isBlank()) {
                var endpointSaved=store.load(LocalCredentials.scope(fallbackUserIdentity));
                if(matches(endpointSaved,settings)) { saved=endpointSaved;store.save(scope,endpointSaved); }
            }
            if(saved==null&&legacyIdentity!=null&&!legacyIdentity.isBlank()) {
                String legacyScope=LocalCredentials.scope(legacyIdentity);
                var legacy=store.load(legacyScope);
                if(matches(legacy,settings)) { saved=legacy;store.save(scope,legacy);store.delete(legacyScope); }
            }
            if(matches(saved,settings)) { apiKey=saved.apiKey();access=saved.access();refresh=saved.refresh();expires=saved.expires(); }
        } catch(Exception e) { ClientMod.say("无法读取本机登录凭据，请重新登录；未输出敏感数据。"); }
    }
    private static boolean matches(LocalCredentials.Secret saved,ClientSettings settings) {
        return saved!=null&&saved.endpoint().equals(settings.baseUrl)&&(saved.clientId().equals(settings.clientId)||(saved.access().isBlank()&&saved.refresh().isBlank()));
    }
    private static boolean matchesProfile(LocalCredentials.Secret saved,ClientSettings.ProviderProfile profile) {
        if (saved == null || profile == null) return false;
        String url = normalizeBaseUrl(profile.baseUrl);
        String cid = profile.isTokenNest()
            ? ((profile.clientId == null || profile.clientId.isBlank()) ? TokenNestOAuth.DEFAULT_CLIENT_ID : profile.clientId)
            : (profile.clientId == null ? "" : profile.clientId);
        return url.equals(saved.endpoint()) && (cid.equals(saved.clientId()) || (saved.access().isBlank() && saved.refresh().isBlank()));
    }
    public synchronized SavedAuthKind inspectSavedAuth(String userIdentity, ClientSettings.ProviderProfile profile) {
        if (userIdentity == null || userIdentity.isBlank() || profile == null) return SavedAuthKind.NONE;
        String url = normalizeBaseUrl(profile.baseUrl);
        String cid = profile.isTokenNest()
            ? ((profile.clientId == null || profile.clientId.isBlank()) ? TokenNestOAuth.DEFAULT_CLIENT_ID : profile.clientId)
            : (profile.clientId == null ? "" : profile.clientId);
        String targetScope = LocalCredentials.scope(userCredentialIdentity(userIdentity, profile.id, url, cid));
        if (Objects.equals(scope, targetScope) && Objects.equals(boundEndpoint, url)) {
            if (!access.isBlank() || !refresh.isBlank()) return SavedAuthKind.OAUTH;
            if (!apiKey.isBlank()) return SavedAuthKind.API_KEY;
        }
        try {
            var saved = store.load(targetScope);
            if (saved == null && !profile.isTokenNest()) {
                saved = store.load(LocalCredentials.scope("user:" + userIdentity + "|endpoint:" + url + "|client:" + cid));
            }
            if (!matchesProfile(saved, profile)) return SavedAuthKind.NONE;
            if (!saved.access().isBlank() || !saved.refresh().isBlank()) return SavedAuthKind.OAUTH;
            if (!saved.apiKey().isBlank()) return SavedAuthKind.API_KEY;
        } catch (Exception ignored) {}
        return SavedAuthKind.NONE;
    }
    public synchronized void saveProviderApiKey(String userIdentity, ClientSettings.ProviderProfile profile, String rawKey) {
        if (userIdentity == null || userIdentity.isBlank()) throw new IllegalStateException("无法获取当前玩家身份");
        String trimmed = rawKey == null ? "" : rawKey.trim();
        if (trimmed.isEmpty()) return;
        String url = normalizeBaseUrl(profile.baseUrl);
        String cid = profile.isTokenNest()
            ? ((profile.clientId == null || profile.clientId.isBlank()) ? TokenNestOAuth.DEFAULT_CLIENT_ID : profile.clientId)
            : (profile.clientId == null ? "" : profile.clientId);
        String targetScope = LocalCredentials.scope(userCredentialIdentity(userIdentity, profile.id, url, cid));
        try {
            store.save(targetScope, new LocalCredentials.Secret(trimmed, "", "", 0L, url, cid));
        } catch (Exception e) {
            throw new IllegalStateException("本地凭据保存失败", e);
        }
        if (Objects.equals(scope, targetScope)) {
            clearMemory();
            boundEndpoint = url;
            boundClientId = cid;
            apiKey = trimmed;
        }
    }
    public synchronized void deleteProviderCredentials(String userIdentity, ClientSettings.ProviderProfile profile) {
        if (userIdentity == null || userIdentity.isBlank() || profile == null) return;
        String url = normalizeBaseUrl(profile.baseUrl);
        String cid = profile.isTokenNest()
            ? ((profile.clientId == null || profile.clientId.isBlank()) ? TokenNestOAuth.DEFAULT_CLIENT_ID : profile.clientId)
            : (profile.clientId == null ? "" : profile.clientId);
        String targetScope = LocalCredentials.scope(userCredentialIdentity(userIdentity, profile.id, url, cid));
        try {
            store.delete(targetScope);
        } catch (Exception e) {
            throw new IllegalStateException("无法删除本地凭据", e);
        }
        if (Objects.equals(scope, targetScope)) {
            clearMemory();
        }
    }
    public synchronized void configure(ClientSettings settings){
        publicProvider=settings.isOpenCodeFree();
        if(!boundEndpoint.equals(settings.baseUrl)||!boundClientId.equals(settings.clientId)) {clearMemory();boundEndpoint=settings.baseUrl;boundClientId=settings.clientId;}
    }
    private void persist(){
        if(scope==null)throw new IllegalStateException("尚未进入世界，无法保存凭据");
        try{store.save(scope,new LocalCredentials.Secret(apiKey,access,refresh,expires,boundEndpoint,boundClientId));}
        catch(Exception e){throw new IllegalStateException("本地凭据保存失败",e);}
    }
    public synchronized void setKey(String key) {clearMemory();apiKey=key.trim();persist();}
    private void clearMemory(){sessionVersion++;modelTypes=Map.of();catalogKey="";apiKey="";access="";refresh="";expires=0;if(callback!=null){callback.stop(0);callback=null;}}
    public synchronized void logout(){clearMemory();publicProvider=false;scope=null;}
    public synchronized void forget(){try{if(scope!=null)store.delete(scope);}catch(Exception e){throw new IllegalStateException("无法删除本地凭据",e);}clearMemory();}
    public boolean ready(){return publicProvider||!apiKey.isBlank()||!access.isBlank()||!refresh.isBlank();}
    public synchronized long sessionVersion(){return sessionVersion;}
    public synchronized boolean loginPending(){return callback!=null;}
    public synchronized String authStatus(){return callback!=null?"auth_pending":!access.isBlank()||!refresh.isBlank()?"auth_logged_in":!apiKey.isBlank()?"auth_api_key":"auth_signed_out";}
    public synchronized void cancelLogin(){if(callback!=null){callback.stop(0);callback=null;}}
    static HttpClient client(String proxy) {
        String normalized = proxy == null ? "" : proxy.trim();
        if (!normalized.isEmpty()) {
            URI u = URI.create(normalized);
            if (!"http".equals(u.getScheme()) || u.getHost() == null || u.getPort() < 1 || u.getUserInfo() != null)
                throw new IllegalArgumentException("代理格式应为 http://主机:端口");
        }
        if (CLIENTS.size() > 8) CLIENTS.clear();
        return CLIENTS.computeIfAbsent(normalized, key -> {
            // Pin HTTP/1.1 to avoid JDK HttpClient HTTP/2 ALPN/idle-stream stalls behind CDN/Nginx gateways.
            HttpClient.Builder b = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER);
            if (!key.isEmpty()) {
                URI u = URI.create(key);
                b.proxy(ProxySelector.of(new InetSocketAddress(u.getHost(), u.getPort())));
            }
            return b.build();
        });
    }
    /** Normalizes common user input mistakes (trailing slashes or pasted endpoint suffixes) before validation. */
    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("/+$", "");
        for (String suffix : List.of("/chat/completions", "/responses", "/models")) {
            if (s.endsWith(suffix)) {
                s = s.substring(0, s.length() - suffix.length()).replaceAll("/+$", "");
                break;
            }
        }
        return s;
    }
    public static URI endpoint(String base) {
        URI u = URI.create(base.replaceAll("/+$", ""));
        String host = u.getHost();
        boolean loopbackHttp = "http".equals(u.getScheme()) && host != null
            && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "::1".equals(host) || "[::1]".equals(host));
        if ((!"https".equals(u.getScheme()) && !loopbackHttp) || host == null || u.getUserInfo() != null || u.getQuery() != null || u.getFragment() != null)
            throw new IllegalArgumentException("API 地址必须为无凭据、无查询参数的 HTTPS URL（或本机 localhost HTTP）");
        return u;
    }
    private static JsonObject read(HttpResponse<java.io.InputStream> response, int max) throws Exception {
        try (var input = response.body()) {
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new PiDiagnostics.HttpFailure(response.statusCode(), ModelRetry.retryAfterMs(response.headers()));
            byte[] bytes = input.readNBytes(max + 1);
            if (bytes.length > max) throw new IllegalStateException("响应过大");
            String ct = response.headers().firstValue("Content-Type").orElse("");
            return ModelResponseReader.parse(new String(bytes, StandardCharsets.UTF_8), ct);
        }
    }
    private synchronized String bearer(ClientSettings settings) throws Exception {
        if (settings != null && settings.isOpenCodeFree()) return OpenCodeZen.PUBLIC_KEY;
        if (access.isBlank()&&refresh.isBlank()) return apiKey;
        TokenNestOAuth.requireApi(settings.baseUrl);
        if(!boundClientId.equals(settings.clientId)||!boundEndpoint.equals(settings.baseUrl))throw new IllegalStateException("登录配置已改变，请重新登录");
        if (expires <= System.currentTimeMillis() + 30_000) {
            if (refresh.isBlank()) throw new IllegalStateException("请重新登录");
            tokens(settings, "grant_type=refresh_token&refresh_token=" + enc(refresh) + "&client_id=" + enc(settings.clientId));
        }
        return access;
    }
    public JsonObject agentTurn(ClientSettings settings, JsonArray messages, JsonArray tools) throws Exception {
        return agentTurn(settings, messages, tools, () -> false, (pings, bytes) -> {});
    }
    public JsonObject agentTurn(ClientSettings settings, JsonArray messages, JsonArray tools, BooleanSupplier cancelled) throws Exception {
        return agentTurn(settings, messages, tools, cancelled, (pings, bytes) -> {});
    }
    public JsonObject agentTurn(ClientSettings settings, JsonArray messages, JsonArray tools, BooleanSupplier cancelled, LivenessListener liveness) throws Exception {
        if (cancelled.getAsBoolean()) throw new InterruptedException("请求已取消");
        long version;
        String token;
        synchronized (this) {
            version = sessionVersion;
            token = bearer(settings);
        }
        BooleanSupplier stopped = () -> cancelled.getAsBoolean() || sessionVersion() != version;
        if(token.isBlank())throw new IllegalStateException("请先登录或配置密钥");
        String protocol=settings.modelProtocol;
        if(protocol.equals("auto")) {
            if(!catalogKey(settings).equals(catalogKey)) {
                try{listModels(settings);}catch(InterruptedException e){throw e;}catch(Exception unavailable){
                    synchronized(this){if(version!=sessionVersion)throw new InterruptedException("登录状态已改变");modelTypes=Map.of();catalogKey=catalogKey(settings);}
                }
            }
            protocol=modelType(settings,settings.model);
        }
        String path=ModelProtocol.path(protocol);
        boolean preferStream = true;
        String activeEffort = settings.reasoningEffort == null ? "default" : settings.reasoningEffort;
        int activeMaxTokens = defaultMaxOutputTokens(settings.baseUrl, settings.model);
        boolean modularRecoveryNudge = false;
        int thinkingRecoveries = 0;
        Exception last=null;
        for(int attempt=1;attempt<=ModelRetry.MAX_ATTEMPTS;attempt++) {
            if(stopped.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException("请求已取消");
            if (attempt > 1) {
                synchronized (this) {
                    if (sessionVersion != version) throw new InterruptedException("登录状态已改变");
                    token = bearer(settings);
                }
                if (token.isBlank()) throw new IllegalStateException("请先登录或配置密钥");
                // The Pi watchdog measures inactivity across the whole model turn.
                liveness.onAlive(0, 0L);
            }
            long attemptStartMs = System.currentTimeMillis();
            boolean usedStream = preferStream;
            JsonArray effectiveMessages = modularRecoveryNudge ? withThinkingRecoveryNudge(messages) : messages;
            JsonObject baseBody = ModelProtocol.body(protocol, settings.model, effectiveMessages, tools);
            if (activeMaxTokens != ModelProtocol.MAX_OUTPUT_TOKENS) {
                baseBody.addProperty("responses".equals(protocol) ? "max_output_tokens" : "max_tokens", activeMaxTokens);
            }
            JsonObject body = withReasoningEffort(baseBody, protocol, settings.model, activeEffort);
            if (settings.isOpenCodeFree()) {
                // The free tier only answers the client's own turn shape: the
                // agent prompt, its tool table and a streamed body.
                if ("responses".equals(protocol)) OpenCodeZen.applyResponsesShape(body);
                else OpenCodeZen.applyChatScaffold(body);
            }
            try {
                JsonObject message = ModelProtocol.message(protocol,cancellableApiRequest.request(settings,token,path,body,usedStream,liveness,stopped));
                if (stopped.getAsBoolean()) throw new InterruptedException("请求已取消");
                if (settings.isOpenCodeFree()) OpenCodeZen.dropScaffoldToolCalls(message, tools);
                return message;
            } catch(Exception failure) {
                last=failure;
                if(stopped.getAsBoolean() || failure instanceof InterruptedException) throw new InterruptedException("请求已取消");
                if (isReasoningParamRejection(failure) && !"default".equals(activeEffort)) {
                    NO_REASONING_MODELS.add(settings.baseUrl + "|" + settings.model);
                    activeEffort = "default";
                    LOGGER.info("Model {} does not accept reasoning_effort; retrying with provider default", settings.model);
                    continue;
                }
                if (isReasoningParamRejection(failure) && activeMaxTokens > FALLBACK_MAX_OUTPUT_TOKENS) {
                    CAPPED_OUTPUT_MODELS.add(settings.baseUrl + "|" + settings.model);
                    activeMaxTokens = FALLBACK_MAX_OUTPUT_TOKENS;
                    LOGGER.info("Model {} rejected max_tokens={}; retrying with {}", settings.model, ModelProtocol.MAX_OUTPUT_TOKENS, activeMaxTokens);
                    continue;
                }
                long spentMs = System.currentTimeMillis() - attemptStartMs;
                String desc = describeFailureSafe(failure);
                long retryAfterMs = failure instanceof PiDiagnostics.HttpFailure http ? http.retryAfterMs : 0;
                long waitMs = ModelRetry.delayAfter(attempt, retryAfterMs);
                boolean thinkingLimit = isThinkingLimitFailure(failure);
                boolean canRetry = waitMs != ModelRetry.STOP && retryableModelFailure(failure) && (!thinkingLimit || thinkingRecoveries < 2);
                LOGGER.warn("AI model HTTP attempt {}/{} failed (model={}, protocol={}, effort={}, maxTokens={}, stream={}, messages={}, spentMs={}, retryDelayMs={}, error={})",
                    attempt, ModelRetry.MAX_ATTEMPTS, settings.model, protocol, activeEffort, activeMaxTokens, usedStream,
                    effectiveMessages.size(), spentMs, canRetry ? waitMs : ModelRetry.STOP, desc);
                if (!canRetry) {
                    throw failure;
                }
                if (thinkingLimit) {
                    thinkingRecoveries++;
                    activeEffort = stepDownEffortAfterThinkingExhaustion(activeEffort, settings.baseUrl, settings.model);
                    modularRecoveryNudge = true;
                }
                liveness.onAlive(0, 0L);
                sleepCancellable(waitMs, stopped);
            }
        }
        throw last == null ? new IllegalStateException("模型请求失败") : last;
    }

    private static int defaultMaxOutputTokens(String baseUrl, String modelId) {
        if (modelId != null && CAPPED_OUTPUT_MODELS.contains(baseUrl + "|" + modelId)) return FALLBACK_MAX_OUTPUT_TOKENS;
        String lower = modelId == null ? "" : modelId.toLowerCase(Locale.ROOT);
        if (lower.startsWith("gpt-3.5")) return 4096;
        if (lower.startsWith("gpt-4o") || lower.startsWith("gpt-4-turbo")) return FALLBACK_MAX_OUTPUT_TOKENS;
        return ModelProtocol.MAX_OUTPUT_TOKENS;
    }

    private static boolean isThinkingLimitFailure(Throwable failure) {
        for (Throwable c = failure; c != null; c = c.getCause()) {
            if (c instanceof ModelProtocol.ThinkingLimitFailure) return true;
        }
        return false;
    }

    static String stepDownEffortAfterThinkingExhaustion(String currentEffort, String baseUrl, String modelId) {
        if (modelId != null && NO_REASONING_MODELS.contains(baseUrl + "|" + modelId)) return "default";
        return switch (currentEffort == null ? "default" : currentEffort) {
            case "default" -> "high";
            case "high" -> "medium";
            case "medium", "low" -> "low";
            default -> "high";
        };
    }

    private static JsonArray withThinkingRecoveryNudge(JsonArray messages) {
        JsonArray copy = messages.deepCopy();
        JsonObject nudge = new JsonObject();
        nudge.addProperty("role", "user");
        nudge.addProperty("content", THINKING_LIMIT_RECOVERY_NUDGE);
        copy.add(nudge);
        return copy;
    }

    private static String describeFailureSafe(Throwable failure) {
        for (Throwable c = failure; c != null; c = c.getCause()) {
            if (c instanceof ModelProtocol.ResponseFailure rf) return rf.getClass().getSimpleName() + "(" + rf.getMessage() + ")";
            if (c instanceof PiDiagnostics.HttpFailure hf) return "HTTP_" + hf.code;
            if (c instanceof java.net.http.HttpTimeoutException hte) return "HttpTimeout(" + hte.getMessage() + ")";
        }
        return failure.getClass().getSimpleName();
    }

    static JsonObject withReasoningEffort(JsonObject baseBody, String protocol, String modelId, String effort) {
        if (effort == null || effort.isBlank() || "default".equals(effort)) return baseBody;
        if (modelId != null && NO_REASONING_MODELS.stream().anyMatch(k -> k.endsWith("|" + modelId))) return baseBody;
        String lower = modelId == null ? "" : modelId.toLowerCase(Locale.ROOT);
        // Known classic non-reasoning chat models skip reasoning_effort proactively
        if (lower.startsWith("gpt-4o") || lower.startsWith("gpt-4-turbo") || lower.startsWith("gpt-3.5")) return baseBody;
        JsonObject copy = baseBody.deepCopy();
        if ("responses".equals(protocol)) {
            JsonObject r = new JsonObject();
            r.addProperty("effort", effort);
            copy.add("reasoning", r);
        } else {
            copy.addProperty("reasoning_effort", effort);
        }
        return copy;
    }

    private static boolean isReasoningParamRejection(Throwable failure) {
        for (Throwable c = failure; c != null; c = c.getCause()) {
            if (c instanceof PiDiagnostics.HttpFailure hf && (hf.code == 400 || hf.code == 422)) return true;
        }
        return false;
    }

    private static boolean isTimeoutFailure(Throwable failure) {
        for (Throwable c = failure; c != null; c = c.getCause()) {
            if (c instanceof java.net.http.HttpTimeoutException || c instanceof TimeoutException) return true;
        }
        return false;
    }

    private static void sleepCancellable(long millis, BooleanSupplier cancelled) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        for (long remaining = deadline - System.nanoTime(); remaining > 0; remaining = deadline - System.nanoTime()) {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedException("请求已取消");
            TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(50), remaining));
        }
    }

    private static boolean retryableModelFailure(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if(cause instanceof InterruptedException) return false;
            if(cause instanceof ModelProtocol.ResponseFailure rf) return rf.retryable();
            if(cause instanceof PiDiagnostics.HttpFailure http) return ModelRetry.isTransientStatus(http.code);
            if(cause instanceof javax.net.ssl.SSLHandshakeException || cause instanceof javax.net.ssl.SSLPeerUnverifiedException) return false;
            if(cause instanceof java.io.IOException || cause instanceof com.google.gson.JsonParseException
                || cause instanceof IllegalStateException) return true;
        }
        return false;
    }

    /** Probes authentication, endpoint reachability, latency, and available model catalog without sending prompts. */
    public ProbeResult probe(ClientSettings settings) throws Exception {
        long start = System.nanoTime();
        String token;
        long version;
        synchronized (this) {
            token = bearer(settings);
            version = sessionVersion;
        }
        if (token.isBlank()) throw new IllegalStateException("请先完成 TokenNest 登录或填写 API 密钥");
        try {
            List<String> models = listModels(settings);
            long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            String chosen = settings.model.isBlank() ? (models.isEmpty() ? "" : models.getFirst()) : settings.model;
            String resolvedProtocol = settings.modelProtocol.equals("auto") ? modelType(settings, chosen) : settings.modelProtocol;
            return new ProbeResult(latencyMs, models.size(), chosen, resolvedProtocol, true);
        } catch (PiDiagnostics.HttpFailure hf) {
            // Custom OpenAI-compatible gateways sometimes omit GET /models (404/405) while supporting completions.
            if ((hf.code == 404 || hf.code == 405) && !settings.baseUrl.equals(TokenNestOAuth.API_BASE) && !settings.model.isBlank()) {
                synchronized (this) {
                    if (sessionVersion != version) throw new InterruptedException("连接状态已改变");
                }
                long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
                String resolvedProtocol = settings.modelProtocol.equals("auto") ? "chat" : settings.modelProtocol;
                return new ProbeResult(latencyMs, 0, settings.model, resolvedProtocol, false);
            }
            throw hf;
        }
    }
    List<String> delegationModels(ClientSettings settings) throws Exception {
        if (catalogKey(settings).equals(catalogKey) && !modelTypes.isEmpty()) return List.copyOf(modelTypes.keySet());
        try { return listModels(settings); }
        catch (InterruptedException interrupted) { throw interrupted; }
        catch (Exception unavailable) { return List.of(settings.model); }
    }
    public List<String> listModels(ClientSettings settings) throws Exception {
        long catalogVersion;
        synchronized(this){catalogVersion=sessionVersion;}
        if (settings.isOpenCodeFree()) {
            // Zen's free catalog is public metadata; no caller /models call is made.
            Map<String,String> free = OpenCodeZen.catalog(settings);
            synchronized(this) {
                if(sessionVersion!=catalogVersion)throw new InterruptedException("模型查询期间登录状态已改变");
                modelTypes=Collections.unmodifiableMap(new LinkedHashMap<>(free));catalogKey=catalogKey(settings);
            }
            return List.copyOf(free.keySet());
        }
        String token;long version;
        synchronized(this) {token=bearer(settings);version=sessionVersion;}
        if(token.isBlank())throw new IllegalStateException("请先登录或配置密钥");
        var catalog=AgentModels.catalog(apiRequest.request(settings,token,"/models",null),settings.modelProtocol);
        synchronized(this) {
            if(sessionVersion!=version)throw new InterruptedException("模型查询期间登录状态已改变");
            modelTypes=catalog;catalogKey=catalogKey(settings);
        }
        return List.copyOf(catalog.keySet());
    }
    public List<String> listGroups(ClientSettings settings) throws Exception {
        TokenNestOAuth.requireApi(settings.baseUrl);
        String token;long version;
        synchronized(this){if(access.isBlank()&&refresh.isBlank())throw new IllegalStateException("API密钥绑定自身渠道；切换渠道请使用TokenNest登录");token=bearer(settings);version=sessionVersion;}
        JsonObject reply=apiRequest.request(settings,token,"/api/oauth2/groups",null);
        JsonObject data=reply.getAsJsonObject("data");if(data==null)throw new IllegalArgumentException("渠道列表格式无效");
        List<String> groups=new ArrayList<>();for(String group:data.keySet()) {
            try{top.goldgom.aibotassist.ModelProtocol.validate("auto",group,true);groups.add(group);}catch(IllegalArgumentException ignored){}
        }
        synchronized(this){if(sessionVersion!=version)throw new InterruptedException("登录状态已改变");}
        return List.copyOf(groups);
    }

    public synchronized URI login(ClientSettings settings, Consumer<String> status) throws Exception {
        return login(settings,status,()->{});
    }
    public synchronized URI login(ClientSettings settings, Consumer<String> status,Runnable authorized) throws Exception {
        if (scope == null) throw new IllegalStateException("请进入游戏世界后再登录 TokenNest");
        TokenNestOAuth.requireApi(settings.baseUrl);
        configure(settings);
        if (settings.clientId.isBlank()) throw new IllegalStateException("请先填写注册的 TokenNest OAuth client_id");
        if (callback != null) throw new IllegalStateException("登录已在等待浏览器授权");
        String loginScope=scope;
        String verifier = random(), state = random();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String redirect = TokenNestOAuth.redirect(server.getAddress().getPort());
        callback = server;
        server.createContext(TokenNestOAuth.CALLBACK_PATH, exchange -> {
            Map<String, String> query;
            try {
                if (callback != server || !"GET".equals(exchange.getRequestMethod()) || !TokenNestOAuth.CALLBACK_PATH.equals(exchange.getRequestURI().getPath())) throw new IllegalArgumentException();
                query = TokenNestOAuth.callbackQuery(exchange.getRequestURI().getRawQuery(), state);
            } catch (IllegalArgumentException invalid) {
                callbackResponse(exchange, 400, "Invalid callback. Continue authorization in the original browser tab.");
                return; // Stray or forged requests must not consume the legitimate login session.
            }
            String result = "Authorization failed. Return to Minecraft.";
            try {
                if (query.containsKey("error")) {
                    result = "Authorization declined. You can close this tab and return to Minecraft.";
                    status.accept("TokenNest 授权已取消，可重新发起登录。");
                } else {
                    finishLogin(loginScope,server,settings, "grant_type=authorization_code&client_id=" + enc(settings.clientId) + "&code=" + enc(query.get("code")) + "&redirect_uri=" + enc(redirect) + "&code_verifier=" + enc(verifier));
                    result = "Signed in. You can close this tab and return to Minecraft.";
                    status.accept("TokenNest 登录成功，已保存到本机当前玩家的凭据库。");
                    authorized.run();
                }
            } catch (Exception e) { status.accept("TokenNest 授权失败或已过期，请重试；未输出令牌或服务端响应。"); }
            try { callbackResponse(exchange, 200, result); }
            finally { closeLogin(server); }
        });
        server.start();
        timer.schedule(() -> { if (closeLogin(server)) status.accept("TokenNest 登录等待超时。"); }, 180, TimeUnit.SECONDS);
        return TokenNestOAuth.authorization(settings.clientId,server.getAddress().getPort(),state,verifier);
    }
    private synchronized boolean closeLogin(HttpServer server) {
        if (callback != server) return false;
        callback = null;server.stop(0);return true;
    }
    private static void callbackResponse(com.sun.net.httpserver.HttpExchange exchange,int status,String result) throws java.io.IOException {
        boolean ok = result.startsWith("Signed in");
        String badgeColor = ok ? "#4ade80" : (status >= 400 ? "#f87171" : "#fbbf24");
        String zhNote = ok ? "授权已完成，现在可以关闭此页面并返回 Minecraft。" : "请返回 Minecraft 查看状态或重新发起授权。";
        String html = "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><title>TokenNest Authorization</title>"
            + "<style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0c131d;color:#eef4fb;font-family:system-ui,-apple-system,sans-serif}"
            + ".card{max-width:420px;padding:28px 32px;border-radius:12px;background:#131f2e;border:1px solid #263a52;box-shadow:0 12px 32px rgba(0,0,0,.45)}"
            + ".dot{display:inline-block;width:10px;height:10px;border-radius:50%;margin-right:8px;background:" + badgeColor + "}"
            + "h1{font-size:18px;margin:0 0 10px}p{margin:6px 0;color:#adc0d6;font-size:14px;line-height:1.5}</style></head>"
            + "<body><div class=\"card\"><h1><span class=\"dot\"></span>TokennestMinecraftDelegate</h1><p>"
            + result + "</p><p>" + zhNote + "</p></div></body></html>";
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type","text/html; charset=utf-8");
        exchange.getResponseHeaders().set("Content-Security-Policy","default-src 'none'; style-src 'unsafe-inline'");
        exchange.getResponseHeaders().set("Cache-Control","no-store");
        exchange.getResponseHeaders().set("Referrer-Policy","no-referrer");
        exchange.getResponseHeaders().set("X-Content-Type-Options","nosniff");
        try {exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);}finally{exchange.close();}
    }
    private synchronized void finishLogin(String expected,HttpServer server,ClientSettings settings,String form)throws Exception{
        if(!java.util.Objects.equals(scope,expected)||callback!=server||!boundEndpoint.equals(settings.baseUrl)||!boundClientId.equals(settings.clientId))throw new IllegalStateException("登录世界或配置已改变");
        tokens(settings,form);
    }
    private synchronized void tokens(ClientSettings s, String form) throws Exception {
        TokenNestOAuth.requireApi(s.baseUrl);
        JsonObject o = tokenRequest.request(s,form);
        String newAccess = o.get("access_token").getAsString();
        if (newAccess.isBlank()) throw new IllegalStateException();
        if(o.has("token_type")&&!"Bearer".equalsIgnoreCase(o.get("token_type").getAsString()))throw new IllegalStateException("不支持的令牌类型");
        long lifetime=o.has("expires_in")?o.get("expires_in").getAsBigDecimal().longValueExact():3600;
        if(lifetime<=0)throw new IllegalStateException("无效令牌有效期");
        String nextRefresh=o.has("refresh_token")?o.get("refresh_token").getAsString():form.startsWith("grant_type=refresh_token")?refresh:"";
        access = newAccess; apiKey = "";
        refresh = nextRefresh;
        expires = System.currentTimeMillis() + Math.min(lifetime, 86400) * 1000;
        persist();
        if(!form.startsWith("grant_type=refresh_token"))sessionVersion++;
    }
    static HttpRequest apiHttpRequest(ClientSettings settings,String token,String path,JsonObject body) {
        return apiHttpRequest(settings, token, path, body, false);
    }
    private static HttpRequest apiHttpRequest(ClientSettings settings,String token,String path,JsonObject body,boolean streaming) {
        boolean zen=settings.isOpenCodeFree();
        URI base=endpoint(zen?OpenCodeZen.transportBase(settings):settings.baseUrl);
        URI target=path.startsWith("/api/oauth2/")?URI.create(NEST+path):URI.create(base+path);
        JsonObject payload = body;
        if (streaming && body != null && !body.has("stream")) {
            payload = body.deepCopy();
            payload.addProperty("stream", true);
        }
        HttpRequest.Builder request=HttpRequest.newBuilder(target)
            .header("Authorization","Bearer "+token).header("Content-Type","application/json");
        // Short timeout only on metadata GETs; model POST liveness is governed by socket heartbeat monitoring so long thinking never times out while alive.
        if (payload == null) {
            request.timeout(Duration.ofSeconds(25));
        }
        if (streaming && payload != null && !zen) {
            request.header("Accept", "text/event-stream, application/json");
        }
        if (zen) {
            // The free tier answers the client's own identity only: the AI SDK
            // user agent, the CLI client marker, a clock-derived session pair
            // and the project id a CLI reports outside a checkout.
            request.header("Accept", "*/*");
            request.header("User-Agent", OpenCodeZen.USER_AGENT);
            request.header("x-opencode-client", OpenCodeZen.CLIENT_NAME);
            request.header("x-opencode-project", OpenCodeZen.PROJECT_ID);
            String session = OpenCodeZen.sessionId();
            request.header("x-opencode-session", session);
            request.header("x-opencode-session-id", session);
            request.header("x-opencode-request", OpenCodeZen.turnRequestId());
        }
        if(base.toString().equals(TokenNestOAuth.API_BASE))request.header("X-TokenNest-Group",settings.group);
        if(payload==null)request.GET();else request.POST(HttpRequest.BodyPublishers.ofString(payload.toString()));
        return request.build();
    }
    private static JsonObject requestApi(ClientSettings settings,String token,String path,JsonObject body) throws Exception {
        return read(client(settings.proxy).send(apiHttpRequest(settings,token,path,body),HttpResponse.BodyHandlers.ofInputStream()),body==null?1_000_000:top.goldgom.aibotassist.PacketChunks.MAX_BYTES);
    }
    private static JsonObject requestApiCancellable(ClientSettings settings,String token,String path,JsonObject body,boolean allowStream,LivenessListener liveness,BooleanSupplier cancelled) throws Exception {
        if (body != null && allowStream) {
            try {
                return executeAsyncHttp(client(settings.proxy), apiHttpRequest(settings, token, path, body, true),
                    top.goldgom.aibotassist.PacketChunks.MAX_BYTES,
                    MODEL_STREAM_HEADER_TIMEOUT_MS, MODEL_SOCKET_DEAD_TIMEOUT_MS, liveness, cancelled);
            } catch (PiDiagnostics.HttpFailure hf) {
                if (hf.code != 400) throw hf;
            }
        }
        int maxBytes = body == null ? 1_000_000 : top.goldgom.aibotassist.PacketChunks.MAX_BYTES;
        long headerTimeout = body == null ? 25_000L : MODEL_NON_STREAM_HEADER_TIMEOUT_MS;
        return executeAsyncHttp(client(settings.proxy), apiHttpRequest(settings, token, path, body, false),
            maxBytes, headerTimeout, MODEL_SOCKET_DEAD_TIMEOUT_MS, liveness, cancelled);
    }
    static JsonObject executeAsyncHttp(
        HttpClient httpClient, HttpRequest req, int maxBytes,
        long firstByteTimeoutMs, long socketDeadTimeoutMs, long hardTimeoutMs,
        BooleanSupplier cancelled
    ) throws Exception {
        return executeAsyncHttp(httpClient, req, maxBytes, firstByteTimeoutMs, socketDeadTimeoutMs, (p, b) -> {}, cancelled);
    }
    static JsonObject executeAsyncHttp(
        HttpClient httpClient, HttpRequest req, int maxBytes,
        long firstByteTimeoutMs, long socketDeadTimeoutMs,
        LivenessListener liveness, BooleanSupplier cancelled
    ) throws Exception {
        if (cancelled.getAsBoolean()) throw new InterruptedException("请求已取消");
        long startMs = System.currentTimeMillis();
        var lastSocketByteMs = new java.util.concurrent.atomic.AtomicLong(startMs);
        var headersArrived = new java.util.concurrent.atomic.AtomicBoolean(false);
        var bytesReceived = new java.util.concurrent.atomic.AtomicLong(0L);
        var realDataBytes = new java.util.concurrent.atomic.AtomicLong(0L);
        var heartbeatLines = new java.util.concurrent.atomic.AtomicInteger(0);
        var streamRef = new java.util.concurrent.atomic.AtomicReference<java.io.InputStream>();

        CompletableFuture<HttpResponse<java.io.InputStream>> httpFuture =
            httpClient.sendAsync(req, HttpResponse.BodyHandlers.ofInputStream());

        CompletableFuture<JsonObject> fullFuture = httpFuture.thenApplyAsync(response -> {
            headersArrived.set(true);
            lastSocketByteMs.set(System.currentTimeMillis());
            liveness.onAlive(0, 0L);
            try (var input = response.body()) {
                streamRef.set(input);
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new CompletionException(new PiDiagnostics.HttpFailure(
                        response.statusCode(), ModelRetry.retryAfterMs(response.headers())));
                }
                String ct = response.headers().firstValue("Content-Type").orElse("");
                boolean sse = ct.toLowerCase(Locale.ROOT).startsWith("text/event-stream");
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(Math.min(maxBytes, 16_384));
                StringBuilder lineBuf = new StringBuilder();
                byte[] buf = new byte[8192];
                int n;
                while ((n = input.read(buf)) != -1) {
                    lastSocketByteMs.set(System.currentTimeMillis());
                    bytesReceived.addAndGet(n);
                    if (cancelled.getAsBoolean()) throw new CompletionException(new InterruptedException("请求已取消"));
                    out.write(buf, 0, n);
                    if (out.size() > maxBytes) throw new CompletionException(new IllegalStateException("响应过大"));
                    String chunkStr = new String(buf, 0, n, StandardCharsets.UTF_8);
                    if (!sse && !chunkStr.startsWith(":") && !chunkStr.startsWith("data:") && !chunkStr.startsWith("event:") && realDataBytes.get() == 0 && heartbeatLines.get() == 0) {
                        realDataBytes.addAndGet(n);
                    } else {
                        sse = true;
                        lineBuf.append(chunkStr);
                        int nl;
                        while ((nl = lineBuf.indexOf("\n")) >= 0) {
                            String oneLine = lineBuf.substring(0, nl).trim();
                            lineBuf.delete(0, nl + 1);
                            if (oneLine.isEmpty()) continue;
                            if (oneLine.startsWith(":")) {
                                heartbeatLines.incrementAndGet();
                            } else if (oneLine.startsWith("data:")) {
                                String payload = oneLine.substring(5).trim();
                                if (!isEmptyAssistantRoleShell(payload)) {
                                    realDataBytes.addAndGet(payload.length());
                                }
                            }
                        }
                    }
                    liveness.onAlive(heartbeatLines.get(), realDataBytes.get());
                }
                return ModelResponseReader.parse(out.toString(StandardCharsets.UTF_8), ct);
            } catch (CompletionException ce) {
                throw ce;
            } catch (Exception ex) {
                throw new CompletionException(ex);
            } finally {
                streamRef.set(null);
            }
        }, STREAM_READERS);

        Runnable abortIo = () -> {
            httpFuture.cancel(true);
            fullFuture.cancel(true);
            var s = streamRef.getAndSet(null);
            if (s != null) {
                try { s.close(); } catch (Exception ignored) {}
            }
        };

        while (true) {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                abortIo.run();
                throw new InterruptedException("请求已取消");
            }
            long now = System.currentTimeMillis();
            if (!headersArrived.get() && now - startMs >= firstByteTimeoutMs) {
                abortIo.run();
                throw new java.net.http.HttpTimeoutException("first_byte_timeout(" + (now - startMs) + "ms)");
            }
            if (headersArrived.get()) {
                // Pure server-liveness monitor: as long as heartbeats (: ping) or data bytes arrive within socketDeadTimeoutMs, NEVER time out!
                long socketSilenceMs = now - lastSocketByteMs.get();
                if (socketSilenceMs >= socketDeadTimeoutMs) {
                    abortIo.run();
                    throw new java.net.http.HttpTimeoutException("socket_dead_timeout(socketIdle=" + socketSilenceMs + "ms, bytes=" + bytesReceived.get() + ", dataBytes=" + realDataBytes.get() + ", pings=" + heartbeatLines.get() + ")");
                }
            }
            try {
                return fullFuture.get(50, TimeUnit.MILLISECONDS);
            } catch (TimeoutException ignored) {
                // Poll cancellation & idle stream progress every 50ms.
            } catch (ExecutionException ee) {
                Throwable cause = ee.getCause();
                while (cause instanceof CompletionException && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                if (cause instanceof Exception ex) throw ex;
                throw new RuntimeException(cause);
            }
        }
    }
    private static boolean isEmptyAssistantRoleShell(String payload) {
        if (payload.isEmpty() || payload.equals("[DONE]")) return true;
        // Synthetic initial role chunk or pure reasoning_content chunk before candidate output begins:
        if (!payload.contains("\"tool_calls\"")) {
            if (payload.contains("\"reasoning_content\"") && !payload.contains("\"content\":\"")) return true;
            return payload.contains("\"role\":\"assistant\"")
                && (payload.contains("\"content\":\"\"") || !payload.contains("\"content\""));
        }
        return false;
    }

    private static JsonObject requestTokens(ClientSettings settings,String form) throws Exception {
        HttpRequest request=HttpRequest.newBuilder(URI.create(NEST+"/api/oauth2/token")).timeout(Duration.ofSeconds(25))
            .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build();
        return read(client(settings.proxy).send(request,HttpResponse.BodyHandlers.ofInputStream()),32_000);
    }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static String random() { byte[] b = new byte[32]; new SecureRandom().nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
}


package top.goldgom.aibotassist.client;

import dev.architectury.platform.Platform;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import top.goldgom.aibotassist.AIBotAssist;

public final class ClientSettings {
    public static final String TOKENNEST_PROVIDER_ID = "tokennest";
    private static final int MAX_PROVIDERS = 32;

    public static final class ProviderProfile {
        public String id = "";
        public String kind = "custom";
        public String label = "";
        public String baseUrl = "";
        public String model = "";
        public String group = "default";
        public String modelProtocol = "auto";
        public String reasoningEffort = "default";
        public String proxy = "";
        public String clientId = TokenNestOAuth.DEFAULT_CLIENT_ID;

        public ProviderProfile() {}

        public static ProviderProfile createTokenNest() {
            ProviderProfile p = new ProviderProfile();
            p.id = TOKENNEST_PROVIDER_ID;
            p.kind = "tokennest";
            p.label = "TokenNest";
            p.baseUrl = TokenNestOAuth.API_BASE;
            p.group = "default";
            p.modelProtocol = "auto";
            p.reasoningEffort = "default";
            p.clientId = TokenNestOAuth.DEFAULT_CLIENT_ID;
            return p;
        }

        /** Anonymous OpenCode Zen preset: no account, free models only. */
        public static ProviderProfile createOpenCodeFree() {
            ProviderProfile p = new ProviderProfile();
            p.id = OpenCodeZen.PROVIDER_ID;
            p.kind = "opencode";
            p.label = OpenCodeZen.LABEL;
            p.baseUrl = OpenCodeZen.BASE_URL;
            p.model = OpenCodeZen.DEFAULT_MODEL;
            p.group = "default";
            p.modelProtocol = "auto";
            p.reasoningEffort = "default";
            p.clientId = "";
            return p;
        }

        public static ProviderProfile createCustom(String id, String label, String baseUrl, String model) {
            ProviderProfile p = new ProviderProfile();
            p.id = (id == null || id.isBlank()) ? newCustomProviderId() : id.trim();
            p.kind = "custom";
            String normalizedUrl = AiConnection.normalizeBaseUrl(baseUrl);
            p.baseUrl = normalizedUrl;
            p.label = (label == null || label.isBlank()) ? inferProviderLabel(normalizedUrl) : label.trim();
            p.model = model == null ? "" : model.trim();
            p.group = "default";
            p.modelProtocol = "auto";
            p.reasoningEffort = "default";
            p.clientId = "";
            return p;
        }

        public boolean isTokenNest() {
            return "tokennest".equalsIgnoreCase(kind) || TOKENNEST_PROVIDER_ID.equals(id);
        }

        public boolean isOpenCodeFree() {
            return "opencode".equalsIgnoreCase(kind) || OpenCodeZen.PROVIDER_ID.equals(id);
        }

        public ProviderProfile copy() {
            ProviderProfile c = new ProviderProfile();
            c.id = id;
            c.kind = kind;
            c.label = label;
            c.baseUrl = baseUrl;
            c.model = model;
            c.group = group;
            c.modelProtocol = modelProtocol;
            c.reasoningEffort = reasoningEffort;
            c.proxy = proxy;
            c.clientId = clientId;
            return c;
        }

        public void normalizeAndValidate() {
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) {
                throw new IllegalArgumentException("提供商 ID 无效");
            }
            if (kind == null || (!kind.equals("tokennest") && !kind.equals("custom") && !kind.equals("opencode"))) {
                throw new IllegalArgumentException("提供商类型无效");
            }
            baseUrl = AiConnection.normalizeBaseUrl(baseUrl);
            if (isTokenNest()) {
                id = TOKENNEST_PROVIDER_ID;
                kind = "tokennest";
                baseUrl = TokenNestOAuth.API_BASE;
                if (label == null || label.isBlank()) label = "TokenNest";
                if (clientId == null || clientId.isBlank() || clientId.equals("tnc_aibotassist")) {
                    clientId = TokenNestOAuth.DEFAULT_CLIENT_ID;
                }
            } else if (isOpenCodeFree()) {
                id = OpenCodeZen.PROVIDER_ID;
                kind = "opencode";
                baseUrl = OpenCodeZen.BASE_URL;
                if (label == null || label.isBlank()) label = OpenCodeZen.LABEL;
                clientId = "";
                group = "default";
                if (model == null || model.isBlank()) model = OpenCodeZen.DEFAULT_MODEL;
            } else {
                if (label == null || label.isBlank()) label = inferProviderLabel(baseUrl);
                if (clientId == null) clientId = "";
            }
            label = label.trim();
            if (label.isEmpty() || label.length() > 40 || label.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("提供商名称无效");
            }
            if (model == null) model = "";
            model = model.trim();
            if (model.length() > 100) throw new IllegalArgumentException("模型名称过长");
            if (proxy == null) proxy = "";
            proxy = proxy.trim();
            if (proxy.length() > 200) throw new IllegalArgumentException("代理地址过长");
            if (clientId == null || !clientId.matches("[A-Za-z0-9_-]{0,200}")) {
                throw new IllegalArgumentException("clientId 无效");
            }
            if (group == null || group.isBlank()) group = "default";
            if (modelProtocol == null || modelProtocol.isBlank()) modelProtocol = "auto";
            if (reasoningEffort == null || reasoningEffort.isBlank()) reasoningEffort = "default";
            if (!Set.of("low", "medium", "high", "default").contains(reasoningEffort)) {
                throw new IllegalArgumentException("思考强度无效");
            }
            top.goldgom.aibotassist.ModelProtocol.validate(modelProtocol, group, true);
            AiConnection.endpoint(baseUrl);
        }
    }

    public String name = "AI", baseUrl = TokenNestOAuth.API_BASE, model = "", proxy = "", clientId = TokenNestOAuth.DEFAULT_CLIENT_ID;
    public String group = "default", modelProtocol = "auto", reasoningEffort = "default", imeMode = "system";
    public String activeProviderId = TOKENNEST_PROVIDER_ID;
    public List<ProviderProfile> providers = new ArrayList<>();
    public String piExecutable = "bun", piRuntime = "";
    public int blockLimit = top.goldgom.aibotassist.Plan.DEFAULT_BLOCK_LIMIT;
    public boolean visualCalibration = true;
    public boolean hudEnabled = true;
    public double hudOpacity = 0.55;
    public boolean skillsEnabled = true;
    public boolean autoSkillMatch = true;
    public List<String> disabledExtensions = new ArrayList<>();
    public List<String> disabledSkills = new ArrayList<>();
    public transient String gameLanguage = "en_us";

    private static String profile="";
    private transient String ownerProfile=profile;
    private static Path globalPath() { return Platform.getConfigFolder().resolve("aibotassist-client.json"); }
    private static Path path() {
        return profile.isEmpty() ? globalPath() : Platform.getConfigFolder().resolve("aibotassist/profiles").resolve(profile+".json");
    }
    static void bindProfile(String next) {
        if (next.equals(profile)) return;
        profile=next;
        ClientMod.settings=load();
        top.goldgom.aibotassist.api.client.AgentClientExtensions.setDisabled(ClientMod.settings.disabledExtensions);
        if (net.minecraft.client.Minecraft.getInstance().player!=null) ClientMod.rebindActiveConnection();
    }
    public static Path customSkillsDir() { return Platform.getConfigFolder().resolve("aibotassist/skills"); }
    public static Path customSkillsDirOrNull() {
        try { return customSkillsDir(); } catch (Throwable ignored) { return null; }
    }

    public static String newCustomProviderId() {
        return "custom-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    public static String inferProviderLabel(String rawUrl) {
        try {
            URI u = URI.create(AiConnection.normalizeBaseUrl(rawUrl));
            String host = u.getHost();
            if (host == null || host.isBlank()) return "Custom API";
            String lower = host.toLowerCase(Locale.ROOT);
            if (lower.contains("goldgom.top")) return "TokenNest";
            if (lower.contains("deepseek.com")) return "DeepSeek";
            if (lower.contains("openai.com")) return "OpenAI";
            if (lower.contains("openrouter.ai")) return "OpenRouter";
            if (lower.contains("siliconflow.")) return "SiliconFlow";
            if (lower.contains("googleapis.com")) return "Google Gemini";
            if (lower.contains("aliyuncs.com")) return "DashScope";
            if (lower.contains("volces.com")) return "Volcengine Ark";
            if (lower.contains("moonshot.cn")) return "Moonshot Kimi";
            if (lower.contains("bigmodel.cn")) return "Zhipu GLM";
            if (lower.contains("anthropic.com")) return "Anthropic";
            if (lower.equals("127.0.0.1") || lower.equals("localhost") || lower.equals("::1") || lower.equals("[::1]")) {
                return u.getPort() > 0 ? "Local :" + u.getPort() : "Local API";
            }
            if (lower.startsWith("api.")) host = host.substring(4);
            return host.length() > 28 ? host.substring(0, 28) : host;
        } catch (Exception ignored) {
            return "Custom API";
        }
    }

    public static ClientSettings load() {
        try {
            ClientSettings s = AIBotAssist.JSON.fromJson(Files.readString(Files.exists(path()) ? path() : globalPath()), ClientSettings.class);
            if (s.clientId == null || s.clientId.isBlank() || s.clientId.equals("tnc_aibotassist")) {
                s.clientId = TokenNestOAuth.DEFAULT_CLIENT_ID;
            }
            s.ensureProvidersInitialized();
            s.applyActiveProviderToTopLevel();
            s.validate();
            return s;
        } catch (Exception e) {
            ClientSettings fresh = new ClientSettings();
            fresh.ensureProvidersInitialized();
            return fresh;
        }
    }

    /** Ensures TokenNest profile exists and migrates legacy single-endpoint configs into structured provider profiles. */
    public void ensureProvidersInitialized() {
        if (providers == null) providers = new ArrayList<>();
        if (providers.isEmpty()) {
            ProviderProfile tn = ProviderProfile.createTokenNest();
            tn.clientId = (clientId == null || clientId.isBlank() || clientId.equals("tnc_aibotassist"))
                ? TokenNestOAuth.DEFAULT_CLIENT_ID
                : clientId;
            String normalizedTop = AiConnection.normalizeBaseUrl(baseUrl);
            if (normalizedTop.isEmpty() || TokenNestOAuth.API_BASE.equals(normalizedTop)) {
                tn.model = model == null ? "" : model;
                tn.group = (group == null || group.isBlank()) ? "default" : group;
                tn.modelProtocol = (modelProtocol == null || modelProtocol.isBlank()) ? "auto" : modelProtocol;
                tn.reasoningEffort = (reasoningEffort == null || reasoningEffort.isBlank()) ? "default" : reasoningEffort;
                tn.proxy = proxy == null ? "" : proxy;
                providers.add(tn);
                activeProviderId = TOKENNEST_PROVIDER_ID;
            } else {
                providers.add(tn);
                ProviderProfile migrated = ProviderProfile.createCustom("custom-migrated", inferProviderLabel(normalizedTop), normalizedTop, model);
                migrated.modelProtocol = (modelProtocol == null || modelProtocol.isBlank()) ? "auto" : modelProtocol;
                migrated.reasoningEffort = (reasoningEffort == null || reasoningEffort.isBlank()) ? "default" : reasoningEffort;
                migrated.proxy = proxy == null ? "" : proxy;
                providers.add(migrated);
                activeProviderId = migrated.id;
            }
            return;
        }

        boolean hasTokenNest = false;
        for (ProviderProfile p : providers) {
            if (p == null) continue;
            if (p.isOpenCodeFree()) {
                p.id = OpenCodeZen.PROVIDER_ID;
                p.kind = "opencode";
                p.baseUrl = OpenCodeZen.BASE_URL;
                if (p.label == null || p.label.isBlank()) p.label = OpenCodeZen.LABEL;
                if (p.model == null || p.model.isBlank()) p.model = OpenCodeZen.DEFAULT_MODEL;
                if (p.modelProtocol == null || p.modelProtocol.isBlank()) p.modelProtocol = "auto";
                p.clientId = "";
                continue;
            }
            if (p.isTokenNest()) {
                p.id = TOKENNEST_PROVIDER_ID;
                p.kind = "tokennest";
                p.baseUrl = TokenNestOAuth.API_BASE;
                if (p.label == null || p.label.isBlank()) p.label = "TokenNest";
                if (p.clientId == null || p.clientId.isBlank() || p.clientId.equals("tnc_aibotassist")) {
                    p.clientId = TokenNestOAuth.DEFAULT_CLIENT_ID;
                }
                hasTokenNest = true;
                break;
            }
        }
        if (!hasTokenNest) {
            providers.addFirst(ProviderProfile.createTokenNest());
        }
        if (activeProviderId == null || activeProviderId.isBlank() || findProvider(activeProviderId) == null) {
            activeProviderId = TOKENNEST_PROVIDER_ID;
        }
    }

    public ProviderProfile findProvider(String id) {
        if (id == null || providers == null) return null;
        for (ProviderProfile p : providers) {
            if (p != null && id.equals(p.id)) return p;
        }
        return null;
    }

    public ProviderProfile tokenNestProvider() {
        ensureProvidersInitialized();
        ProviderProfile found = findProvider(TOKENNEST_PROVIDER_ID);
        if (found == null) {
            found = ProviderProfile.createTokenNest();
            providers.addFirst(found);
        }
        return found;
    }

    public ProviderProfile activeProvider() {
        ensureProvidersInitialized();
        ProviderProfile active = findProvider(activeProviderId);
        return active != null ? active : tokenNestProvider();
    }

    /** True when the active provider is the anonymous OpenCode Zen free tier. */
    public boolean isOpenCodeFree() {
        ProviderProfile active = providers == null ? null : findProvider(activeProviderId);
        return active != null && active.isOpenCodeFree();
    }

    public void applyActiveProviderToTopLevel() {
        if (providers == null || providers.isEmpty()) return;
        ProviderProfile p = findProvider(activeProviderId);
        if (p == null) p = findProvider(TOKENNEST_PROVIDER_ID);
        if (p == null) return;
        activeProviderId = p.id;
        baseUrl = p.baseUrl;
        model = p.model == null ? "" : p.model;
        group = (p.group == null || p.group.isBlank()) ? "default" : p.group;
        modelProtocol = (p.modelProtocol == null || p.modelProtocol.isBlank()) ? "auto" : p.modelProtocol;
        reasoningEffort = (p.reasoningEffort == null || p.reasoningEffort.isBlank()) ? "default" : p.reasoningEffort;
        proxy = p.proxy == null ? "" : p.proxy;
        clientId = p.isTokenNest()
            ? ((p.clientId == null || p.clientId.isBlank()) ? TokenNestOAuth.DEFAULT_CLIENT_ID : p.clientId)
            : (p.clientId == null ? "" : p.clientId);
    }

    public void syncTopLevelToActiveProvider() {
        if (providers == null || providers.isEmpty()) return;
        ProviderProfile p = findProvider(activeProviderId);
        if (p == null) return;
        p.model = model == null ? "" : model;
        p.group = (group == null || group.isBlank()) ? "default" : group;
        p.modelProtocol = (modelProtocol == null || modelProtocol.isBlank()) ? "auto" : modelProtocol;
        p.reasoningEffort = (reasoningEffort == null || reasoningEffort.isBlank()) ? "default" : reasoningEffort;
        p.proxy = proxy == null ? "" : proxy;
        if (!p.isTokenNest() && !p.isOpenCodeFree()) {
            p.baseUrl = AiConnection.normalizeBaseUrl(baseUrl);
        }
    }

    public void upsertProvider(ProviderProfile incoming, boolean makeActive) {
        ensureProvidersInitialized();
        ProviderProfile clean = incoming.copy();
        clean.normalizeAndValidate();
        int idx = -1;
        for (int i = 0; i < providers.size(); i++) {
            if (providers.get(i) != null && clean.id.equals(providers.get(i).id)) {
                idx = i;
                break;
            }
        }
        if (idx >= 0) {
            providers.set(idx, clean);
        } else {
            if (providers.size() >= MAX_PROVIDERS) {
                throw new IllegalArgumentException("最多可保存 " + MAX_PROVIDERS + " 个 API 提供商");
            }
            providers.add(clean);
        }
        if (makeActive) {
            activeProviderId = clean.id;
            applyActiveProviderToTopLevel();
        } else if (clean.id.equals(activeProviderId)) {
            applyActiveProviderToTopLevel();
        }
    }

    public boolean activateProvider(String id) {
        ensureProvidersInitialized();
        ProviderProfile target = findProvider(id);
        if (target == null) return false;
        activeProviderId = target.id;
        applyActiveProviderToTopLevel();
        return true;
    }

    public boolean removeProvider(String id) {
        if (id == null || TOKENNEST_PROVIDER_ID.equals(id)) return false;
        ensureProvidersInitialized();
        boolean removed = providers.removeIf(p -> p != null && id.equals(p.id));
        if (!removed) return false;
        if (id.equals(activeProviderId)) {
            ProviderProfile fallback = providers.stream()
                .filter(p -> p != null && !p.isTokenNest())
                .findFirst()
                .orElseGet(this::tokenNestProvider);
            activeProviderId = fallback.id;
            applyActiveProviderToTopLevel();
        }
        return true;
    }

    public void validate() {
        if (name == null || !name.matches("[\\p{L}\\p{N}_-]{1,24}") || model == null || model.length() > 100
            || proxy == null || proxy.length() > 200 || clientId == null || !clientId.matches("[A-Za-z0-9_-]{0,200}")) throw new IllegalArgumentException("设置无效");
        if (piExecutable == null || piExecutable.isBlank() || piRuntime == null) throw new IllegalArgumentException("Pi运行时配置为空");
        if (!Double.isFinite(hudOpacity) || hudOpacity < 0.15 || hudOpacity > 0.85) throw new IllegalArgumentException("HUD透明度范围为0.15到0.85");
        if (disabledExtensions == null) disabledExtensions = new ArrayList<>();
        if (disabledSkills == null) disabledSkills = new ArrayList<>();
        if (disabledSkills.size() > 64 || disabledSkills.stream().anyMatch(s -> s == null || !top.goldgom.aibotassist.AgentSkills.validName(s)))
            throw new IllegalArgumentException("禁用的技能列表无效");
        if (reasoningEffort == null || reasoningEffort.isBlank()) reasoningEffort = "default";
        if (!Set.of("low", "medium", "high", "default").contains(reasoningEffort))
            throw new IllegalArgumentException("思考强度须为 low / medium / high / default");
        if (imeMode == null || imeMode.isBlank()) imeMode = "system";
        if (!Set.of("builtin", "system", "en").contains(imeMode))
            throw new IllegalArgumentException("输入法模式须为 builtin / system / en");
        if (activeProviderId == null || activeProviderId.isBlank()) activeProviderId = TOKENNEST_PROVIDER_ID;
        if (!activeProviderId.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("当前提供商 ID 无效");
        if (providers == null) providers = new ArrayList<>();
        if (providers.size() > MAX_PROVIDERS) throw new IllegalArgumentException("提供商数量超限");
        Set<String> seenIds = new HashSet<>();
        for (ProviderProfile p : providers) {
            if (p == null) throw new IllegalArgumentException("提供商配置为空");
            p.normalizeAndValidate();
            if (!seenIds.add(p.id)) throw new IllegalArgumentException("提供商 ID 重复：" + p.id);
        }
        top.goldgom.aibotassist.Plan.checkLimit(blockLimit, 0);
        top.goldgom.aibotassist.ModelProtocol.validate(modelProtocol, group, true);
        AiConnection.endpoint(baseUrl);
    }

    public void save() throws Exception {
        if (!ownerProfile.equals(profile)) throw new IllegalStateException("数据模块已切换，请重新打开设置");
        validate();
        Path target=path();
        Files.createDirectories(target.getParent());
        Path temp=Files.createTempFile(target.getParent(),"preferences-",".tmp");
        try {
            Files.writeString(temp,AIBotAssist.JSON.toJson(this));
            try { Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }
}

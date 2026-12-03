package top.goldgom.aibotassist.client;

import java.util.*;
import java.util.regex.Pattern;

/** Classifies model ids into vendor families so long catalogs can be browsed by origin. */
public final class ModelFamilies {
    public static final String OTHER = "other";

    private record Rule(String key, String label, Pattern pattern, Set<String> vendors) {}

    private static final String START = "(?:^|[^a-z0-9])";
    private static final List<Rule> RULES = List.of(
        rule("openai", "OpenAI", START + "(?:gpt|chatgpt|codex|davinci|o[1-9](?:$|[^0-9a-z]))", "openai", "azure"),
        rule("anthropic", "Anthropic", "claude", "anthropic"),
        rule("google", "Google", START + "(?:gemini|gemma|palm)", "google", "vertex", "google-ai-studio"),
        rule("deepseek", "DeepSeek", "deepseek", "deepseek", "deepseek-ai"),
        rule("qwen", "Qwen", START + "(?:qwen|qwq|qvq|tongyi)", "qwen", "alibaba", "aliyun", "dashscope"),
        rule("zhipu", "Zhipu GLM", START + "(?:glm|chatglm|cogview|codegeex)", "zhipu", "zhipuai", "thudm", "z-ai", "zai-org"),
        rule("moonshot", "Moonshot Kimi", START + "(?:kimi|moonshot)", "moonshotai", "moonshot"),
        rule("doubao", "Doubao", START + "(?:doubao|seed)", "bytedance", "volcengine", "bytedance-seed"),
        rule("xai", "xAI Grok", START + "grok", "x-ai", "xai"),
        rule("mistral", "Mistral", "(?:mistral|mixtral|codestral|ministral|pixtral|magistral|devstral)", "mistralai", "mistral"),
        rule("minimax", "MiniMax", START + "(?:minimax|abab)", "minimax"),
        rule("meta", "Meta Llama", "llama", "meta", "meta-llama"),
        rule("hunyuan", "Tencent Hunyuan", "hunyuan", "tencent"),
        rule("ernie", "Baidu ERNIE", START + "ernie", "baidu"),
        rule("yi", "01.AI Yi", START + "yi-", "01-ai"),
        rule("microsoft", "Microsoft Phi", START + "phi-?[0-9]", "microsoft"),
        rule("nvidia", "NVIDIA", "nemotron", "nvidia"),
        rule("cohere", "Cohere", START + "(?:command-[ra]|aya)", "cohere")
    );

    private ModelFamilies() {}

    private static Rule rule(String key, String label, String regex, String... vendors) {
        return new Rule(key, label, Pattern.compile(regex), Set.of(vendors));
    }

    /** Returns the family key of a model id, or {@link #OTHER} when no vendor can be recognised. */
    public static String family(String id) {
        if (id == null || id.isBlank()) return OTHER;
        String lower = id.trim().toLowerCase(Locale.ROOT);
        String vendor = "";
        String base = lower;
        int slash = lower.indexOf('/');
        if (slash >= 0) {
            vendor = lower.substring(0, slash);
            base = lower.substring(lower.lastIndexOf('/') + 1);
        }
        for (Rule r : RULES) if (r.pattern().matcher(base).find()) return r.key();
        for (Rule r : RULES) if (r.vendors().contains(vendor)) return r.key();
        return OTHER;
    }

    /** Display label for a known family; {@code null} for {@link #OTHER} so callers can localise it. */
    public static String label(String key) {
        for (Rule r : RULES) if (r.key().equals(key)) return r.label();
        return null;
    }

    /** Groups ids by family in a stable vendor order, keeping catalog order inside each group; unknown ids go last. */
    public static LinkedHashMap<String, List<String>> group(List<String> ids) {
        Map<String, List<String>> buckets = new HashMap<>();
        for (String id : ids) buckets.computeIfAbsent(family(id), k -> new ArrayList<>()).add(id);
        LinkedHashMap<String, List<String>> ordered = new LinkedHashMap<>();
        for (Rule r : RULES) {
            List<String> list = buckets.get(r.key());
            if (list != null) ordered.put(r.key(), List.copyOf(list));
        }
        List<String> other = buckets.get(OTHER);
        if (other != null) ordered.put(OTHER, List.copyOf(other));
        return ordered;
    }
}

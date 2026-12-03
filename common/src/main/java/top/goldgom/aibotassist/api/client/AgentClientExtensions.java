package top.goldgom.aibotassist.api.client;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import top.goldgom.aibotassist.AgentSkills;
import top.goldgom.aibotassist.api.AgentCapability;
import top.goldgom.aibotassist.client.AgentChatState;
import top.goldgom.aibotassist.client.ClientMod;
import top.goldgom.aibotassist.client.PinyinVocabulary;

/** Client entry point for both loaders. Register once during client initialization. */
public final class AgentClientExtensions {
    public static final int API_VERSION = 2;
    public interface Operation { JsonObject execute(JsonObject arguments) throws Exception; }
    public interface Card {
        int height();
        void draw(JsonObject data, GuiGraphics graphics, int width, int mouseX, int mouseY);
        default void click(JsonObject data, int width, int x, int y) {}
    }
    public record Skill(AgentCapability capability, AgentSkills.SkillMeta meta, String markdown) {}
    public record Action(AgentCapability capability, String description, String arguments, Operation handler) {}
    public record Extension(String modId, String title, boolean builtin, Map<String, Skill> skills,
                            Map<String, Card> cards, Map<String, Action> operations, List<InputWord> words) {
        public Extension(String modId, String title, boolean builtin, Map<String, Skill> skills,
                         Map<String, Card> cards, Map<String, Action> operations) {
            this(modId, title, builtin, skills, cards, operations, List.of());
        }
    }
    public static final class Builder {
        private final String owner;
        private final Map<String, Skill> skills = new LinkedHashMap<>();
        private final Map<String, Card> cards = new LinkedHashMap<>();
        private final Map<String, Action> actions = new LinkedHashMap<>();
        private final Set<InputWord> words = new LinkedHashSet<>();
        private Builder(String owner) { this.owner = owner; }
        /** Register a common character or phrase using its automatic Mandarin reading. */
        public void word(String text) {
            words.add(InputWord.fromText(text).orElseThrow(() -> new IllegalArgumentException("Specify pinyin for " + text)));
        }
        /** Supply a reading for jargon or polyphonic characters, e.g. word("重载", "chong'zai"). */
        public void word(String text, String pinyin) {
            words.add(new InputWord(text, pinyin));
        }
        public void skill(String id, AgentCapability capability, String title, String description, List<String> keywords, String markdown) {
            Objects.requireNonNull(capability, "capability");
            if (markdown.isBlank() || markdown.getBytes(StandardCharsets.UTF_8).length > AgentSkills.MAX_SKILL_BYTES)
                throw new IllegalArgumentException("Invalid skill length");
            String name = owner + ":" + key(id);
            put(skills, name, new Skill(capability, new AgentSkills.SkillMeta(name, capability, title, description, false, List.copyOf(keywords), ""), markdown));
        }
        public void card(String id, Card renderer) {
            if (renderer.height() < 12 || renderer.height() > 240) throw new IllegalArgumentException("Card height must be 12..240");
            put(cards, owner + ":" + key(id), renderer);
        }
        public void operation(String id, AgentCapability capability, String description, String arguments, Operation handler) {
            put(actions, owner + ":" + key(id), new Action(
                Objects.requireNonNull(capability, "capability"),
                Objects.requireNonNull(description, "description"),
                Objects.requireNonNull(arguments, "arguments"),
                Objects.requireNonNull(handler, "handler")
            ));
        }
    }
    private static final Map<String, Extension> external = new TreeMap<>(), builtins = new TreeMap<>();
    private static volatile Set<String> disabled = Set.of();
    private static String key(String id) {
        if (id == null || !id.matches("[a-z0-9_][a-z0-9_-]{0,47}")) throw new IllegalArgumentException("Invalid local id: " + id);
        return id;
    }
    private static <V> void put(Map<String, V> map, String id, V value) {
        if (map.putIfAbsent(id, value) != null) throw new IllegalArgumentException("Duplicate id: " + id);
    }
    public static void register(String modId, String title, Consumer<Builder> definition) { install(modId, title, false, definition); }
    public static void registerBuiltin(String modId, String title, Consumer<Builder> definition) { install(modId, title, true, definition); }
    private static void install(String modId, String title, boolean builtin, Consumer<Builder> definition) {
        if (!modId.matches("[a-z][a-z0-9_]{0,63}") || title.isBlank()) throw new IllegalArgumentException("Invalid extension identity");
        Builder builder = new Builder(modId);
        definition.accept(builder);
        var ext = new Extension(modId, title, builtin, Map.copyOf(builder.skills), Map.copyOf(builder.cards), Map.copyOf(builder.actions), List.copyOf(builder.words));
        synchronized (AgentClientExtensions.class) {
            var previous = active(modId);
            List<InputWord> previousWords = previous == null ? List.of() : previous.words();
            put(builtin ? builtins : external, modId, ext);
            if (active(modId) != ext || previousWords.equals(ext.words())) return;
        }
        PinyinVocabulary.refresh();
    }
    public static synchronized List<Extension> installed() {
        var result = new TreeMap<>(builtins);
        result.putAll(external);
        return List.copyOf(result.values());
    }
    public static synchronized Extension active(String modId) {
        return disabled.contains(modId) ? null : external.getOrDefault(modId, builtins.get(modId));
    }
    public static boolean builtinActive(String modId) { var ext = active(modId); return ext != null && ext.builtin(); }
    public static boolean enabled(String modId) { return !disabled.contains(modId); }
    public static void setDisabled(Collection<String> ids) {
        var next = Set.copyOf(ids);
        synchronized (AgentClientExtensions.class) {
            if (disabled.equals(next)) return;
            disabled = next;
        }
        PinyinVocabulary.refresh();
    }
    public static Extension owner(String id) {
        int colon = id.indexOf(':');
        return colon < 1 ? null : active(id.substring(0, colon));
    }
    public static Card card(String id) { var owner = owner(id); return owner == null ? null : owner.cards().get(id); }
    /** Publish on the Minecraft client thread. Old messages keep their serialized card data. */
    public static void postCard(String type, JsonObject payload) {
        if (!Minecraft.getInstance().isSameThread() || card(type) == null) throw new IllegalStateException("Card unavailable");
        var data = payload.deepCopy(); data.addProperty("type", type);
        String body = data.toString();
        if (body.length() > 5800 || body.contains("```")) throw new IllegalArgumentException("Invalid card payload");
        ClientMod.chat.append(AgentChatState.Role.ASSISTANT, "```card\n" + body + "\n```");
    }
    private AgentClientExtensions() {}
}

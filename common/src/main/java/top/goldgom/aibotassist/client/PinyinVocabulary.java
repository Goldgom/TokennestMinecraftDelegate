package top.goldgom.aibotassist.client;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import top.goldgom.aibotassist.api.client.InputWord;

/** Builds block readings on the resource preparation executor. Queries use the last published index. */
public final class PinyinVocabulary extends SimplePreparableReloadListener<Map<String, List<InputWord>>> {
    private static Map<String, List<InputWord>> blocks = Map.of();

    @Override
    protected Map<String, List<InputWord>> prepare(ResourceManager resources, ProfilerFiller profiler) {
        var chinese = ClientLanguage.loadFrom(resources, List.of("zh_cn"), false);
        var names = new TreeMap<String, SortedSet<String>>();
        for (var entry : BuiltInRegistries.BLOCK.entrySet()) {
            String key = entry.getValue().getDescriptionId();
            String name = ChatFormatting.stripFormatting(chinese.getOrDefault(key, ""));
            if (name != null && name.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
                String owner = entry.getKey().location().getNamespace();
                names.computeIfAbsent(owner, ignored -> new TreeSet<>()).add(name);
            }
        }
        var words = new TreeMap<String, List<InputWord>>();
        names.forEach((owner, texts) -> words.put(owner, texts.stream()
            .map(InputWord::fromText).flatMap(Optional::stream).toList()));
        return Collections.unmodifiableMap(words);
    }

    @Override
    protected void apply(Map<String, List<InputWord>> words, ResourceManager resources, ProfilerFiller profiler) {
        replaceBlockWords(words);
    }

    static synchronized void replaceBlockWords(Map<String, List<InputWord>> words) {
        blocks = words;
        refresh();
    }

    public static synchronized void refresh() {
        var words = new LinkedHashSet<InputWord>();
        var explicit = new HashMap<String, Set<String>>();
        for (var ext : AgentClientExtensions.installed()) {
            if (!AgentClientExtensions.enabled(ext.modId()) || ext.words().isEmpty()) continue;
            var texts = new HashSet<String>();
            for (InputWord word : ext.words()) {
                words.add(word);
                texts.add(word.text());
            }
            explicit.put(ext.modId(), texts);
        }
        blocks.forEach((owner, names) -> {
            if (AgentClientExtensions.enabled(owner)) {
                var overrides = explicit.getOrDefault(owner, Set.of());
                for (InputWord word : names) if (!overrides.contains(word.text())) words.add(word);
            }
        });
        if (AgentClientExtensions.enabled("aibotassist")) {
            for (String action : List.of("建造","挖掘","放置","整理箱子","查询配方","统计材料","标记路径点"))
                InputWord.fromText(action).ifPresent(words::add);
        }
        ModWordIndex.current = new ModWordIndex(words);
        PinyinEngine.get().setVocabulary(words);
    }
}

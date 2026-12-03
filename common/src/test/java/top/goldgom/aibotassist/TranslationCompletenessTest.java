package top.goldgom.aibotassist;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.Test;
import top.goldgom.aibotassist.api.AgentCapability;
import top.goldgom.aibotassist.client.ClientIntegrations;
import top.goldgom.aibotassist.client.ClientVision;

import static org.junit.jupiter.api.Assertions.*;

class TranslationCompletenessTest {
    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        return Files.isDirectory(cwd.resolve("common")) ? cwd : cwd.getParent();
    }

    private static Map<String, String> loadLangStrict(Path path) throws Exception {
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        Map<String, String> map = new LinkedHashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(raw))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String k = reader.nextName();
                String v = reader.nextString();
                assertNull(map.put(k, v), "Duplicate translation key '" + k + "' in " + path.getFileName());
                assertFalse(v.isBlank(), "Blank translation value for '" + k + "' in " + path.getFileName());
            }
            reader.endObject();
        }
        return map;
    }

    private static int countPlaceholders(String text) {
        String stripped = text.replace("%%", "");
        int count = 0;
        Matcher m = Pattern.compile("%(?:\\d+\\$)?s").matcher(stripped);
        while (m.find()) count++;
        return count;
    }

    @Test
    void zhCnAndEnUsHaveIdenticalKeysMatchingPlaceholdersAndCompleteRegistryAndUiCoverage() throws Exception {
        Path root = repoRoot();
        Path langDir = root.resolve("common/src/main/resources/assets/aibotassist/lang");
        Map<String, String> zh = loadLangStrict(langDir.resolve("zh_cn.json"));
        Map<String, String> en = loadLangStrict(langDir.resolve("en_us.json"));

        Set<String> onlyZh = new TreeSet<>(zh.keySet());
        onlyZh.removeAll(en.keySet());
        Set<String> onlyEn = new TreeSet<>(en.keySet());
        onlyEn.removeAll(zh.keySet());
        assertTrue(onlyZh.isEmpty(), "Keys present in zh_cn.json but missing in en_us.json: " + onlyZh);
        assertTrue(onlyEn.isEmpty(), "Keys present in en_us.json but missing in zh_cn.json: " + onlyEn);

        for (String key : zh.keySet()) {
            assertEquals(countPlaceholders(zh.get(key)), countPlaceholders(en.get(key)),
                "Format placeholder count mismatch for key: " + key);
        }

        // 1) All blockstates & standalone item models must have translations
        Path blockstatesDir = root.resolve("common/src/main/resources/assets/aibotassist/blockstates");
        Set<String> blockIds = new HashSet<>();
        try (var s = Files.list(blockstatesDir)) {
            for (Path p : s.toList()) {
                String fn = p.getFileName().toString();
                if (!fn.endsWith(".json")) continue;
                String id = fn.substring(0, fn.length() - 5);
                blockIds.add(id);
                assertTrue(zh.containsKey("block.aibotassist." + id), "Missing block translation: block.aibotassist." + id);
            }
        }
        Path itemModelsDir = root.resolve("common/src/main/resources/assets/aibotassist/models/item");
        try (var s = Files.list(itemModelsDir)) {
            for (Path p : s.toList()) {
                String fn = p.getFileName().toString();
                if (!fn.endsWith(".json")) continue;
                String id = fn.substring(0, fn.length() - 5);
                if (!blockIds.contains(id)) {
                    assertTrue(zh.containsKey("item.aibotassist." + id), "Missing item translation: item.aibotassist." + id);
                }
            }
        }

        assertTrue(zh.containsKey("item.aibotassist.orchestration_chip"));
        assertTrue(zh.containsKey("item.aibotassist.orchestration_chip.desc"));
        for (AgentCapability cap : AgentCapability.values()) {
            assertTrue(zh.containsKey("aibotassist.capability." + cap.name().toLowerCase(Locale.ROOT)),
                "Missing capability label: " + cap.name());
        }
        for (String extraKey : List.of(
            "item.aibotassist.swarm_drone.desc1", "item.aibotassist.swarm_drone.desc2",
            "item.aibotassist.creative_terminal.desc1", "item.aibotassist.creative_terminal.desc2",
            "tag.item.trinkets.hand.wireless_terminal", "tag.item.curios.wireless_terminal",
            "tag.block.aibotassist.heat_sinks"
        )) {
            assertTrue(zh.containsKey(extraKey), "Missing tooltip/tag translation: " + extraKey);
        }

        // 3) Every built-in server & client tool must have an aibotassist.tool.<name> display translation
        Set<String> allToolNames = new LinkedHashSet<>();
        allToolNames.addAll(AgentToolCatalog.NAMES);
        allToolNames.addAll(ClientIntegrations.NAMES);
        allToolNames.addAll(List.of(ClientVision.TOOL, ClientVision.MAP_TOOL, "observe_world", "execute_task", "context"));
        for (String tool : allToolNames) {
            assertTrue(zh.containsKey("aibotassist.tool." + tool), "Missing tool display translation: aibotassist.tool." + tool);
        }

        // 4) Scan all Java sources for static translatable(...) / AgentUi.tr(...) / Screen tr(...) keys
        Map<String, String> screenPrefix = Map.of(
            "SettingsScreen.java", "aibotassist.settings.",
            "ServerApiScreen.java", "aibotassist.server_api.",
            "StationControlScreen.java", "aibotassist.station.",
            "GuidePanel.java", "aibotassist.guide.",
            "DeviceControlScreen.java", "aibotassist.device.",
            "ConnectionConfigScreen.java", "aibotassist.connect.",
            "TokenNestConnectScreen.java", "aibotassist.connect.",
            "CustomApiConnectScreen.java", "aibotassist.connect.",
            "TerrainMapCard.java", "aibotassist.map."
        );
        for (int i = 1; i <= 3; i++) {
            assertTrue(zh.containsKey("aibotassist.survival.tier" + i));
            assertTrue(zh.containsKey("aibotassist.mode.desc" + i));
        }
        for (int i = 1; i <= 7; i++) {
            assertTrue(zh.containsKey("aibotassist.ponder.workstation.text_" + i));
        }

        for (var device : UtilityDevice.values()) {
            String key="aibotassist.ponder."+device.path;
            assertTrue(zh.containsKey(key+".header"),key);
            for (int i=1;i<=3;i++) assertTrue(zh.containsKey(key+".text_"+i),key);
        }

        Pattern pTranslatable = Pattern.compile("translatable\\(\\s*\"([a-zA-Z0-9_.-]+)\"\\s*[,)]");
        Pattern pAgentTr = Pattern.compile("AgentUi\\.tr\\(\\s*\"([a-zA-Z0-9_.-]+)\"\\s*[,)]");
        Pattern pLocalTr = Pattern.compile("(?<!AgentUi\\.|ServerApiScreen\\.|TerrainMapCard\\.)\\btr\\(\\s*\"([a-zA-Z0-9_.-]+)\"\\s*[,)]");
        Pattern pCrossTr = Pattern.compile("(ServerApiScreen|TerrainMapCard)\\.tr\\(\\s*\"([a-zA-Z0-9_.-]+)\"\\s*[,)]");

        List<String> missingRefs = new ArrayList<>();
        try (var walk = Files.walk(root.resolve("common/src/main/java"))) {
            for (Path jf : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = Files.readString(jf, StandardCharsets.UTF_8);
                String fileName = jf.getFileName().toString();

                Matcher m1 = pTranslatable.matcher(src);
                while (m1.find()) {
                    String k = m1.group(1);
                    if (k.startsWith("gui.") || k.endsWith(".")) continue;
                    if (!zh.containsKey(k)) missingRefs.add(k + " (" + fileName + ")");
                }
                Matcher m2 = pAgentTr.matcher(src);
                while (m2.find()) {
                    String k = "aibotassist." + m2.group(1);
                    if (k.endsWith(".")) continue;
                    if (!zh.containsKey(k)) missingRefs.add(k + " (" + fileName + ")");
                }
                Matcher m3 = pCrossTr.matcher(src);
                while (m3.find()) {
                    String owner = m3.group(1) + ".java";
                    String k = screenPrefix.get(owner) + m3.group(2);
                    if (!k.endsWith(".") && !zh.containsKey(k)) missingRefs.add(k + " (" + fileName + ")");
                }
                if (screenPrefix.containsKey(fileName)) {
                    String pfx = screenPrefix.get(fileName);
                    Matcher m4 = pLocalTr.matcher(src);
                    while (m4.find()) {
                        String k = pfx + m4.group(1);
                        if (!k.endsWith(".") && !zh.containsKey(k)) missingRefs.add(k + " (" + fileName + ")");
                    }
                }
            }
        }
        assertTrue(missingRefs.isEmpty(), "Missing translation keys referenced in Java code: " + missingRefs);
    }
}

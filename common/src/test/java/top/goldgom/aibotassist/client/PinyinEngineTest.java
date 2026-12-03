package top.goldgom.aibotassist.client;

import java.util.List;
import java.util.Map;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import top.goldgom.aibotassist.api.client.InputWord;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PinyinEngineTest {
    @Test
    void chineseNamesAndPlayerPhrasesHaveTypableReadings() {
        assertEquals("m'e'lv'jie'kou", InputWord.fromText("ME 铝接口").orElseThrow().pinyin());
        assertEquals("liu'si'k'yuan'jian", InputWord.fromText("64K元件").orElseThrow().pinyin());
        assertEquals("chong'zai", new InputWord("重载", "chóng'zài").pinyin());
        assertThrows(IllegalArgumentException.class, () -> new InputWord("无效", "wu''xiao"));
        assertTrue(InputWord.fromText("§").isEmpty());
        assertEquals("整理箱子", PinyinEngine.get().query("zlxz").candidates().getFirst().text());
        assertEquals("建造", PinyinEngine.get().query("jianzao").candidates().getFirst().text());
    }

    @Test
    void extensionAndResourceChangesReplaceCandidatesWithoutLosingSessionSelections() {
        String mod = "pinyin_example";
        String machine = "「重载矿车」";
        var oldName = new InputWord("「铝芯」", "lv'xin");
        var other = new InputWord("「律芯」", "lv'xin");
        try {
            PinyinVocabulary.replaceBlockWords(Map.of(mod, List.of(oldName, new InputWord(machine, "chong'zai'kuang'che")),
                "another_mod", List.of(other)));
            PinyinEngine engine = PinyinEngine.get();
            engine.recordSelection(other.text());
            assertEquals(other.text(), engine.query("lvxin").candidates().getFirst().text());
            AgentClientExtensions.registerBuiltin(mod, "Fallback", b -> b.word("「备用矿车」"));
            assertTrue(candidates("bykc").contains("「备用矿车」"));
            AgentClientExtensions.register(mod, "Mod vocabulary", b -> {
                b.word(machine, "zhong'zai'kuang'che");
                b.word(machine, "zhong'zai'kuang'che");
                b.word("服务器电源管理模块");
                b.word("昇");
            });
            assertFalse(candidates("bykc").contains("「备用矿车」"));
            assertEquals(1L, candidates("zzkc").stream().filter(machine::equals).count());
            assertTrue(ModWordIndex.current.suggestions("服务器电源",5,false,false).words().contains("服务器电源管理模块"));
            assertFalse(candidates("czkc").contains(machine));
            assertTrue(candidates("fwqdyglmk").contains("服务器电源管理模块"));
            assertEquals("检查服务器电源管理模块", candidates("jian'cha'fu'wu'qi'dian'yuan'guan'li'mo'kuai").getFirst());
            assertTrue(candidates("sheng").contains("昇"));
            AgentClientExtensions.setDisabled(List.of(mod));
            assertFalse(candidates("zzkc").contains(machine));
            assertFalse(ModWordIndex.current.suggestions("服务器电源",5,false,false).words().contains("服务器电源管理模块"));
            assertFalse(candidates("lvxin").contains(oldName.text()));
            assertEquals(other.text(), engine.query("lvxin").candidates().getFirst().text());
            AgentClientExtensions.setDisabled(List.of());
            assertTrue(candidates("zzkc").contains(machine));
            assertEquals(other.text(), engine.query("lvxin").candidates().getFirst().text());
            PinyinVocabulary.replaceBlockWords(Map.of(mod, List.of(new InputWord("「绿芯」", "lv'xin"))));
            assertTrue(candidates("lvxin").contains("「绿芯」"));
            assertFalse(candidates("lvxin").contains(oldName.text()));
            assertFalse(candidates("lvxin").contains(other.text()));
        } finally {
            PinyinVocabulary.replaceBlockWords(Map.of());
            AgentClientExtensions.setDisabled(List.of(mod));
        }
    }

    @Test
    void systemSuggestionsRespectNativeCandidatesAndTheTextAtTheCaret() {
        var index = new ModWordIndex(List.of(new InputWord("红石灯","hong'shi'deng"),
            new InputWord("红石粉","hong'shi'fen"),new InputWord("整理箱子","zheng'li'xiang'zi")));
        assertEquals(ModWordIndex.Choices.NONE,index.suggestions("帮我放红石",5,true,false));
        assertEquals(ModWordIndex.Choices.NONE,index.suggestions("帮我放红石",5,false,true));
        assertEquals(ModWordIndex.Choices.NONE,index.suggestions("k'w",3,true,false));
        var choices=index.suggestions("帮我放红石然后离开",5,false,false);
        assertEquals("红石",choices.replace());
        assertTrue(choices.words().containsAll(List.of("红石灯","红石粉")));
        assertEquals(ModWordIndex.Choices.NONE,index.suggestions("/查找红石",5,false,false));
        assertEquals(ModWordIndex.Choices.NONE,index.suggestions("stone",5,false,false));
    }

    private static List<String> candidates(String keys) {
        return PinyinEngine.get().query(keys).candidates().stream().map(PinyinEngine.Candidate::text).toList();
    }

    @Test
    void supportsFullPinyinInitialismsAndMinecraftVocabulary() {
        PinyinEngine engine = PinyinEngine.get();

        var r1 = engine.query("hongshideng");
        assertFalse(r1.empty());
        assertEquals("hong'shi'deng", r1.formattedPreedit());
        assertEquals("红石灯", r1.candidates().getFirst().text());
        assertEquals(11, r1.candidates().getFirst().consumedRawChars());

        var jianpin = engine.query("hsd");
        assertTrue(jianpin.candidates().stream().limit(5).anyMatch(c -> "红石灯".equals(c.text())));

        var jfq = engine.query("jfq");
        assertTrue(jfq.candidates().stream().limit(5).anyMatch(c -> "加法器".equals(c.text())));

        var wsm = engine.query("weishenme");
        assertEquals("为什么", wsm.candidates().getFirst().text());

        var wsmShort = engine.query("wsm");
        assertEquals("为什么", wsmShort.candidates().getFirst().text());

        var jx = engine.query("jixu");
        assertEquals("继续", jx.candidates().getFirst().text());
    }

    @Test
    void synthesizesWholeSentencesAndSupportsProgressiveSegmentSelection() {
        PinyinEngine engine = PinyinEngine.get();
        String input = "bangwojianzaohongshideng";
        var res = engine.query(input);
        assertFalse(res.empty());
        // #1 should be whole-sentence synthesis consuming all 24 raw chars!
        assertEquals("帮我建造红石灯", res.candidates().getFirst().text());
        assertEquals(input.length(), res.candidates().getFirst().consumedRawChars());

        // Leading 2-syllable segment "帮我" (6 chars: "bangwo") must also be offered for step-by-step selection
        var leadingSeg = res.candidates().stream()
            .filter(c -> "帮我".equals(c.text()))
            .findFirst()
            .orElseThrow();
        assertEquals(6, leadingSeg.consumedRawChars());

        // Remaining buffer "jianzaohongshideng" resolves to "建造红石灯"
        var rem = engine.query(input.substring(leadingSeg.consumedRawChars()));
        assertEquals("建造红石灯", rem.candidates().getFirst().text());
    }

    @Test
    void supportsUmlautAndSessionLruFrequencyBoost() {
        PinyinEngine engine = PinyinEngine.get();
        List<String> lvTexts = engine.query("lv").candidates().stream().map(PinyinEngine.Candidate::text).toList();
        assertTrue(lvTexts.contains("绿"));

        // Boost a lower-ranked character for "shi" and verify it rises to #1
        engine.recordSelection("狮");
        assertEquals("狮", engine.query("shi").candidates().getFirst().text());
    }

    @Test
    void smartPunctuationMapsChineseProseWithoutBreakingCommandsCoordsOrBlockIds() {
        // Leading slash stays ASCII for Minecraft commands
        assertNull(PinyinEngine.mapSmartPunctuation('/', "", true));
        // Coordinates, versions, and block IDs stay ASCII
        assertNull(PinyinEngine.mapSmartPunctuation(',', "63", true));
        assertNull(PinyinEngine.mapSmartPunctuation('.', "1.21", true));
        assertNull(PinyinEngine.mapSmartPunctuation(':', "minecraft", true));
        assertNull(PinyinEngine.mapSmartPunctuation('[', "repeater", true));

        // Chinese prose maps cleanly
        assertEquals("，", PinyinEngine.mapSmartPunctuation(',', "你好", true));
        assertEquals("。", PinyinEngine.mapSmartPunctuation('.', "帮我看看", true));
        assertEquals("？", PinyinEngine.mapSmartPunctuation('?', "为什么", true));
        assertEquals("“", PinyinEngine.mapSmartPunctuation('"', "说", true));
        assertEquals("”", PinyinEngine.mapSmartPunctuation('"', "说“好", false));
    }

    @Test
    void nativeBridgeAndSettingsHandleNullWindowAndModesSafely() {
        assertDoesNotThrow(() -> SystemImeBridge.setNativeImeEnabled(0L, false));
        assertDoesNotThrow(() -> SystemImeBridge.setNativeImeEnabled(0L, true));
        assertDoesNotThrow(() -> SystemImeBridge.cancelComposition(0L));
        var snap = SystemImeBridge.syncCursorAndPoll(0L, 100, 200, 20);
        assertFalse(snap.composing());

        ClientSettings s = new ClientSettings();
        assertEquals("system", s.imeMode);
        s.imeMode = "system";
        assertDoesNotThrow(s::validate);
        s.imeMode = "en";
        assertDoesNotThrow(s::validate);
        s.imeMode = "invalid";
        assertThrows(IllegalArgumentException.class, s::validate);
    }
}

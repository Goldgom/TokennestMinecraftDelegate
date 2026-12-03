package top.goldgom.aibotassist.client;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ModelSwitcherLogicTest {
    @Test
    void classifiesCommonVendorsAndRoutedIds() {
        assertEquals("openai", ModelFamilies.family("gpt-6.2-sol"));
        assertEquals("openai", ModelFamilies.family("o3-mini"));
        assertEquals("openai", ModelFamilies.family("openai/gpt-oss-120b"));
        assertEquals("anthropic", ModelFamilies.family("claude-sonnet-4-5"));
        assertEquals("google", ModelFamilies.family("gemini-2.5-pro"));
        assertEquals("deepseek", ModelFamilies.family("deepseek-r1-distill-qwen-32b"));
        assertEquals("qwen", ModelFamilies.family("Qwen/Qwen3-235B-A22B"));
        assertEquals("zhipu", ModelFamilies.family("glm-4.6"));
        assertEquals("moonshot", ModelFamilies.family("moonshotai/kimi-k2"));
        assertEquals("xai", ModelFamilies.family("grok-4"));
        assertEquals("meta", ModelFamilies.family("meta-llama/llama-3.3-70b-instruct"));
        assertEquals("minimax", ModelFamilies.family("MiniMax-M1"));
        assertEquals(ModelFamilies.OTHER, ModelFamilies.family("big-pickle"));
        assertEquals(ModelFamilies.OTHER, ModelFamilies.family(""));
    }

    @Test
    void groupsInVendorOrderAndKeepsCatalogOrderInsideGroups() {
        var groups = ModelFamilies.group(List.of("zeta-x", "claude-b", "gpt-5", "claude-a", "gpt-4o"));
        assertEquals(List.of("openai", "anthropic", ModelFamilies.OTHER), List.copyOf(groups.keySet()));
        assertEquals(List.of("gpt-5", "gpt-4o"), groups.get("openai"));
        assertEquals(List.of("claude-b", "claude-a"), groups.get("anthropic"));
        assertNull(ModelFamilies.label(ModelFamilies.OTHER));
        assertEquals("OpenAI", ModelFamilies.label("openai"));
    }

    @Test
    void wrapsAtWordBoundariesAndBreaksLongTokens() {
        // Every character is 1px wide.
        List<Integer> starts = ComposerLayout.wrap("hello world foo", 11, String::length);
        assertEquals(List.of(0, 12), starts);
        assertEquals(List.of(0, 6), ComposerLayout.wrap("hello world", 8, String::length));
        assertEquals(List.of(0, 4, 8), ComposerLayout.wrap("abcdefghij", 4, String::length));
        assertEquals(List.of(0), ComposerLayout.wrap("", 10, String::length));
        assertEquals(List.of(0, 3), ComposerLayout.wrap("ab\ncd", 100, String::length));
        assertEquals(1, ComposerLayout.lineOf(List.of(0, 4, 8), 4));
        assertEquals(0, ComposerLayout.lineOf(List.of(0, 4, 8), 3));
        assertEquals(2, ComposerLayout.lineEnd("ab\ncd", List.of(0, 3), 0));
    }

    @Test
    void snapsComposerHeightToWholeLinesWithinLimits() {
        assertEquals(ComposerLayout.COMPACT_HEIGHT, ComposerLayout.snapHeight(10, 150));
        assertEquals(ComposerLayout.COMPACT_HEIGHT, ComposerLayout.snapHeight(23, 150));
        int snapped = ComposerLayout.snapHeight(61, 150);
        assertEquals(0, (snapped - ComposerLayout.PADDING * 2) % ComposerLayout.LINE_HEIGHT);
        assertTrue(ComposerLayout.expanded(snapped));
        assertTrue(ComposerLayout.snapHeight(999, 150) <= 150);
        assertEquals(ComposerLayout.COMPACT_HEIGHT, ComposerLayout.snapHeight(80, 20));
    }
}

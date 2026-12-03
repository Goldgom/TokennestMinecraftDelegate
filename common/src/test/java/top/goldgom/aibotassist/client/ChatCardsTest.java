package top.goldgom.aibotassist.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatCardsTest {
    @Test
    void parsesTpCommandItemsAndRecipeCardsAlongsideText() {
        String reply = """
            已在前方找到村庄，并整理了活塞合成表与所需物资：
            ```card
            {"type":"tp","title":"村庄钟楼","x":128,"y":68,"z":-45,"dimension":"minecraft:overworld"}
            {"type":"command","title":"切换晴朗白天","command":"weather clear"}
            ```
            材料与配方如下：
            ```card
            {"type":"items","title":"建造备料","items":[{"id":"oak_log","count":24},"minecraft:oak_planks*64"]}
            ```
            ```card
            {"type":"recipe","title":"活塞","pattern":["PPP","CIC","CRC"],"key":{"P":"oak_planks","C":"cobblestone","I":"iron_ingot","R":"redstone"},"result":{"id":"piston","count":1}}
            ```
            """;
        List<ChatCards.Segment> segments = ChatCards.parse(reply);
        assertEquals(6, segments.size());
        assertInstanceOf(ChatCards.TextSegment.class, segments.get(0));

        ChatCards.TpCard tp = assertInstanceOf(ChatCards.TpCard.class, segments.get(1));
        assertEquals("村庄钟楼", tp.title());
        assertEquals("tp @s 128 68 -45", ChatCards.buildTeleportCommand(tp, "minecraft:overworld"));
        assertEquals("execute in minecraft:overworld run tp @s 128 68 -45", ChatCards.buildTeleportCommand(tp, "minecraft:the_nether"));

        ChatCards.CommandCard cmd = assertInstanceOf(ChatCards.CommandCard.class, segments.get(2));
        assertEquals("/weather clear", cmd.command());
        assertTrue(ChatCards.canDirectExecute(cmd.command()));

        assertInstanceOf(ChatCards.TextSegment.class, segments.get(3));

        ChatCards.ItemsCard items = assertInstanceOf(ChatCards.ItemsCard.class, segments.get(4));
        assertEquals(2, items.items().size());
        assertEquals("minecraft:oak_log", items.items().get(0).id());
        assertEquals(24, items.items().get(0).count());
        assertEquals("minecraft:oak_planks", items.items().get(1).id());
        assertEquals(64, items.items().get(1).count());

        ChatCards.RecipeCard recipe = assertInstanceOf(ChatCards.RecipeCard.class, segments.get(5));
        assertFalse(recipe.smeltingLayout());
        assertEquals("minecraft:crafting_table", recipe.station());
        assertEquals("minecraft:oak_planks", recipe.grid().get(0).id());
        assertEquals("minecraft:iron_ingot", recipe.grid().get(4).id());
        assertEquals("minecraft:redstone", recipe.grid().get(7).id());
        assertEquals("minecraft:piston", recipe.result().id());
    }

    @Test
    void parsesSmeltingRecipeAndBlocksDangerousOneClickCommands() {
        String smeltingMsg = """
            ```card
            {"type":"recipe","title":"烧炼铁锭","kind":"smelting","input":"raw_iron","fuel":"charcoal","result":{"id":"iron_ingot","count":1}}
            ```
            """;
        List<ChatCards.Segment> segs = ChatCards.parse(smeltingMsg);
        assertEquals(1, segs.size());
        ChatCards.RecipeCard smelt = assertInstanceOf(ChatCards.RecipeCard.class, segs.getFirst());
        assertTrue(smelt.smeltingLayout());
        assertEquals("minecraft:furnace", smelt.station());
        assertEquals("minecraft:raw_iron", smelt.grid().getFirst().id());
        assertEquals("minecraft:charcoal", smelt.fuel().id());
        assertEquals("minecraft:iron_ingot", smelt.result().id());

        assertFalse(ChatCards.canDirectExecute("/stop"));
        assertFalse(ChatCards.canDirectExecute("/op Steve"));
        assertFalse(ChatCards.canDirectExecute("minecraft:ban Bob"));
        assertTrue(ChatCards.canDirectExecute("/gamerule keepInventory true"));
    }

    @Test
    void malformedCardBlocksFallbackGracefullyToPlainMarkdown() {
        String broken = "普通说明\n```card\n{not-valid-json\n```\n结尾";
        List<ChatCards.Segment> segs = ChatCards.parse(broken);
        assertEquals(1, segs.size());
        assertInstanceOf(ChatCards.TextSegment.class, segs.getFirst());
    }
}

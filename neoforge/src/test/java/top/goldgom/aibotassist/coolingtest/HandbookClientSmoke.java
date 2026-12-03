package top.goldgom.aibotassist.coolingtest;

import com.klikli_dev.modonomicon.book.Book;
import com.klikli_dev.modonomicon.book.error.BookErrorManager;
import com.klikli_dev.modonomicon.bookstate.BookUnlockStateManager;
import com.klikli_dev.modonomicon.data.BookDataManager;
import com.klikli_dev.modonomicon.data.MultiblockDataManager;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;
import net.minecraft.client.*;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.Handbook;
import top.goldgom.aibotassist.StationBlocks;
import top.goldgom.aibotassist.client.*;

@EventBusSubscriber(modid = "aibotassist_cooling_test", value = Dist.CLIENT)
public final class HandbookClientSmoke {
    private static int tick;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("aibotassist.handbookSmoke")) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null) return;
        tick++;
        Path out = Path.of("handbook-smoke");
        Files.createDirectories(out);

        if (tick == 30) {
            if (!HandbookClient.available()) throw new AssertionError("Modonomicon is not loaded on client");
            var book = BookDataManager.get().getBook(Handbook.BOOK_ID);
            if (book == null) throw new AssertionError("Handbook aibotassist:handbook was not loaded by Modonomicon");
            if (BookErrorManager.get().hasErrors(Handbook.BOOK_ID)) {
                throw new AssertionError("Modonomicon reported book errors: " + BookErrorManager.get().getErrors(Handbook.BOOK_ID));
            }
            if (book.getCategories().size() != 9) {
                throw new AssertionError("Expected 9 categories, got " + book.getCategories().size());
            }
            for (String mb : new String[]{"workstation_grade_1", "workstation_grade_2", "workstation_grade_3", "ai_execution_unit", "cooling_loop_demo"}) {
                if (MultiblockDataManager.get().getMultiblock(ResourceLocation.fromNamespaceAndPath("aibotassist", mb)) == null) {
                    throw new AssertionError("Missing Modonomicon multiblock: " + mb);
                }
            }
            var recipe = mc.level.getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_book"));
            if (recipe.isEmpty()) throw new AssertionError("Missing guide_book crafting recipe");
            if (mc.player.getInventory().countItem(StationBlocks.GUIDE_BOOK.get()) < 1) {
                throw new AssertionError("First-join player did not receive aibotassist:guide_book");
            }
            // Start cleanly in Mode 1 with Starter Choice enabled & pending
            mc.player.connection.sendCommand("aibot survival tier 1");
            mc.player.connection.sendCommand("aibot starter_choice on");
            mc.player.connection.sendCommand("aibot starter_choice reset");
        } else if (tick == 46) {
            assertUnlockedCategories(mc, Set.of(Handbook.CAT_MOD_INTRO, Handbook.CAT_MOD_CONFIG, Handbook.CAT_GUIDE_MODE1), "Mode 1 initial");
            assertWelcomePageCount(mc, 3, "Starter Choice pending -> Page 0 visible");
            // Default open() must land straight on Page 1 showing the Starter Choice!
            HandbookClient.open();
        } else if (tick == 58) {
            snap(mc, out, "01-starter-choice-page1.png");
            // Disabling the prompt applies the configured default and resolves this world.
            mc.player.connection.sendCommand("aibot starter_choice off");
        } else if (tick == 72) {
            assertWelcomePageCount(mc, 2, "Config OFF -> Starter Choice page hidden");
            snap(mc, out, "02-starter-choice-config-off.png");
            // Reset after re-enabling to verify that a new world can choose a mode.
            mc.player.connection.sendCommand("aibot starter_choice on");
            mc.player.connection.sendCommand("aibot starter_choice reset");
        } else if (tick == 86) {
            assertWelcomePageCount(mc, 3, "Config ON before choice -> Starter Choice page restored");
            mc.player.connection.sendCommand("aibot starter_choice mode 3");
        } else if (tick == 102) {
            assertWelcomePageCount(mc, 2, "After Mode 3 selection -> Starter Choice permanently hidden");
            assertUnlockedCategories(mc, Set.of(
                Handbook.CAT_MOD_INTRO, Handbook.CAT_MOD_CONFIG, Handbook.CAT_GUIDE_MODE3_HW, Handbook.CAT_GUIDE_MODE3_CHIPS,
                Handbook.CAT_GUIDE_MODE4_CLUSTER, Handbook.CAT_GUIDE_MODE4_INFRA, Handbook.CAT_GUIDE_MODE4_CHIPS
            ), "Mode 3 hard guide");
            snap(mc, out, "03-hard-mode-guide.png");
            HandbookClient.open(Handbook.CAT_GUIDE_MODE3_HW, ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode3_hw/mode3_execution_unit"));
        } else if (tick == 128) {
            mc.player.connection.sendCommand("aibot survival tier 2");
        } else if (tick == 144) {
            assertUnlockedCategories(mc, Set.of(Handbook.CAT_MOD_INTRO, Handbook.CAT_MOD_CONFIG, Handbook.CAT_GUIDE_MODE2), "Mode 2");
            snap(mc, out, "04-normal-mode-guide.png");
            mc.player.connection.sendCommand("aibot survival tier 1");
        } else if (tick == 160) {
            assertUnlockedCategories(mc, Set.of(Handbook.CAT_MOD_INTRO, Handbook.CAT_MOD_CONFIG, Handbook.CAT_GUIDE_MODE1), "Mode 1");
            snap(mc, out, "05-simple-mode-guide.png");
        } else if (tick == 186) {
            Files.writeString(out.resolve("result.txt"),
                "Handbook verified: three AI game modes, config-disabled prompt, merged hard-mode guide, 0 errors, 9 categories, 5 3D multiblocks & 5 screenshots OK");
            mc.stop();
        }
    }

    private static void assertWelcomePageCount(Minecraft mc, int expectedPages, String label) {
        Book book = BookDataManager.get().getBook(Handbook.BOOK_ID);
        var welcome = book.getEntry(Handbook.ENTRY_WELCOME);
        int actual = welcome.getUnlockedPagesFor(mc.player).size();
        if (actual != expectedPages) {
            throw new AssertionError("[" + label + "] mod_intro/welcome unlocked page count mismatch: expected=" + expectedPages + ", actual=" + actual);
        }
    }

    private static void assertUnlockedCategories(Minecraft mc, Set<ResourceLocation> expected, String label) {
        Book book = BookDataManager.get().getBook(Handbook.BOOK_ID);
        Set<ResourceLocation> actual = book.getCategories().values().stream()
            .filter(c -> BookUnlockStateManager.get().isUnlockedFor(mc.player, c))
            .map(c -> c.getId())
            .collect(Collectors.toSet());
        if (!actual.equals(expected)) {
            throw new AssertionError("[" + label + "] Unlocked categories mismatch. Expected=" + expected + ", actual=" + actual);
        }
    }

    private static void snap(Minecraft mc, Path out, String name) throws Exception {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(out.resolve(name).toFile());
        }
    }
}

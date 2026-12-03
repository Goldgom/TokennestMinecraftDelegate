package top.goldgom.aibotassist.client;

import dev.architectury.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import top.goldgom.aibotassist.Handbook;

/** Client-side Modonomicon bridge for opening the mode-tailored AI Collaborator's Field Manual and handling in-book actions. */
public final class HandbookClient {
    private HandbookClient() {}

    public static void init() {
        Handbook.setClientOpener(HandbookClient::open);
        Handbook.setClientTierSupplier(() -> ClientMod.survivalTier);
        Handbook.setClientStarterPendingSupplier(() -> ClientMod.starterChoicePending);
    }

    public static boolean available() {
        return Platform.isModLoaded("modonomicon");
    }

    public static void open() {
        open(null, null);
    }

    public static void openCategory(ResourceLocation categoryId) {
        open(categoryId, null);
    }

    public static void openCurrentModeGuide() {
        openCategory(Handbook.modeGuideCategory(ClientMod.survivalTier));
    }

    public static void openWorkstationGuide() {
        openCategory(Handbook.workstationGuideCategory(ClientMod.survivalTier));
    }

    public static void onBookStateChanged(boolean tierChanged, boolean starterChanged, int nextTier) {
        if (!available()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        mc.execute(() -> {
            try {
                ModonomiconOpener.handleStateChanged(Handbook.BOOK_ID, tierChanged, starterChanged, nextTier);
            } catch (Throwable ignored) {}
        });
    }

    public static void open(ResourceLocation categoryId, ResourceLocation entryId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (!available()) {
            mc.player.displayClientMessage(Component.translatable("aibotassist.handbook.unavailable"), false);
            return;
        }
        mc.execute(() -> {
            try {
                ModonomiconOpener.open(Handbook.BOOK_ID, categoryId, entryId);
            } catch (Throwable ex) {
                ClientMod.say(Component.translatable("aibotassist.handbook.open_failed").getString());
            }
        });
    }

    public static void handleUiAction(String target) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if ("mode_guide".equals(target)) {
            openCurrentModeGuide();
            return;
        }
        if ("starter_done_portable".equals(target)) {
            open(Handbook.CAT_MOD_INTRO, Handbook.ENTRY_WELCOME);
            return;
        }
        if (available()) {
            try { ModonomiconOpener.closeIfOpen(); } catch (Throwable ignored) {}
        }
        switch (target) {
            case "settings" -> mc.setScreen(new SettingsScreen(null));
            case "modes" -> mc.setScreen(new GameModeScreen(null));
            case "chat" -> {
                if (ClientMod.hasAccess()) mc.setScreen(new AgentChatScreen());
            }
            case "ponder" -> mc.setScreen(new AgentChatScreen(GuideSpec.station()));
            case "map" -> {
                try {
                    top.goldgom.aibotassist.client.compat.NativeMap.showLocal("");
                    mc.setScreen(new AgentChatScreen());
                } catch (Exception | LinkageError unavailable) {
                    ClientMod.say(AgentUi.tr("ext.map_unavailable").getString());
                }
            }
            default -> {}
        }
    }

    /** Isolated inner class so Modonomicon classes are only linked when Modonomicon is loaded. */
    private static final class ModonomiconOpener {
        static void closeIfOpen() {
            var gui = com.klikli_dev.modonomicon.client.gui.BookGuiManager.get();
            if (gui.openBookEntryScreen != null) {
                gui.closeScreenStack(gui.openBookEntryScreen);
            } else if (gui.openBookCategoryScreen != null) {
                gui.closeScreenStack(gui.openBookCategoryScreen);
            } else if (gui.openBookParentScreen != null) {
                gui.closeScreenStack(gui.openBookParentScreen);
            }
        }

        private static void resetWelcomePageIndex(ResourceLocation bookId) {
            var book = com.klikli_dev.modonomicon.data.BookDataManager.get().getBook(bookId);
            var player = Minecraft.getInstance().player;
            if (book == null || player == null) return;
            var welcome = book.getEntry(Handbook.ENTRY_WELCOME);
            if (welcome == null) return;
            var entryState = com.klikli_dev.modonomicon.bookstate.BookVisualStateManager.get().getEntryStateFor(player, welcome);
            if (entryState != null) entryState.openPagesIndex = 0;
        }

        static void handleStateChanged(ResourceLocation bookId, boolean tierChanged, boolean starterChanged, int nextTier) {
            if (starterChanged) resetWelcomePageIndex(bookId);
            var gui = com.klikli_dev.modonomicon.client.gui.BookGuiManager.get();
            if (gui.openBookParentScreen == null || !bookId.equals(gui.openBookParentScreen.getBook().getId())) {
                return;
            }
            if (starterChanged && gui.openBookEntryScreen != null && Handbook.ENTRY_WELCOME.equals(gui.openBookEntryScreen.getEntry().getId())) {
                open(bookId, Handbook.CAT_MOD_INTRO, Handbook.ENTRY_WELCOME);
                return;
            }
            var openCat = gui.openBookCategoryScreen != null ? gui.openBookCategoryScreen.getCategory() : null;
            if (tierChanged && openCat != null && Handbook.isModeSpecificCategory(openCat.getId())) {
                open(bookId, Handbook.modeGuideCategory(nextTier), null);
            }
        }

        static void open(ResourceLocation bookId, ResourceLocation categoryId, ResourceLocation entryId) {
            var book = com.klikli_dev.modonomicon.data.BookDataManager.get().getBook(bookId);
            if (book == null) {
                ClientMod.say(Component.translatable("aibotassist.handbook.not_loaded").getString());
                return;
            }
            var player = Minecraft.getInstance().player;
            var unlockMgr = com.klikli_dev.modonomicon.bookstate.BookUnlockStateManager.get();
            var visualMgr = com.klikli_dev.modonomicon.bookstate.BookVisualStateManager.get();
            var gui = com.klikli_dev.modonomicon.client.gui.BookGuiManager.get();

            closeIfOpen();

            // When this world save still has a pending one-time Starter Choice, open straight to Page 1!
            if (categoryId == null && entryId == null && ClientMod.starterChoicePending) {
                resetWelcomePageIndex(bookId);
                gui.openBook(com.klikli_dev.modonomicon.client.gui.book.BookAddress.ignoreSaved(
                    bookId, Handbook.CAT_MOD_INTRO, Handbook.ENTRY_WELCOME, 0));
                return;
            }

            com.klikli_dev.modonomicon.client.gui.book.BookAddress address;
            if (entryId != null) {
                var entry = book.getEntry(entryId);
                var cat = entry != null ? book.getCategory(entry.getCategoryId()) : null;
                if (entry != null && cat != null && unlockMgr.isUnlockedFor(player, cat) && unlockMgr.isUnlockedFor(player, entry)) {
                    if (Handbook.ENTRY_WELCOME.equals(entryId)) resetWelcomePageIndex(bookId);
                    address = com.klikli_dev.modonomicon.client.gui.book.BookAddress.ignoreSaved(bookId, cat.getId(), entryId, 0);
                } else {
                    address = com.klikli_dev.modonomicon.client.gui.book.BookAddress.ignoreSaved(bookId, Handbook.CAT_MOD_INTRO, null, 0);
                }
            } else if (categoryId != null) {
                var cat = book.getCategory(categoryId);
                if (cat != null && unlockMgr.isUnlockedFor(player, cat)) {
                    address = com.klikli_dev.modonomicon.client.gui.book.BookAddress.ignoreSaved(bookId, categoryId, null, 0);
                } else {
                    address = com.klikli_dev.modonomicon.client.gui.book.BookAddress.ignoreSaved(bookId, Handbook.CAT_MOD_INTRO, null, 0);
                }
            } else {
                var visualState = visualMgr.getBookStateFor(player, book);
                var savedCat = (visualState != null && visualState.openCategory != null)
                    ? book.getCategory(visualState.openCategory)
                    : null;
                if (savedCat != null && unlockMgr.isUnlockedFor(player, savedCat)) {
                    resetWelcomePageIndex(bookId);
                    address = com.klikli_dev.modonomicon.client.gui.book.BookAddress.defaultFor(book);
                } else {
                    address = com.klikli_dev.modonomicon.client.gui.book.BookAddress.ignoreSaved(bookId, Handbook.CAT_MOD_INTRO, null, 0);
                }
            }
            gui.openBook(address);
        }
    }
}

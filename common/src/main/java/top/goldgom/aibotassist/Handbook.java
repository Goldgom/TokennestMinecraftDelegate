package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/** Modonomicon-powered beginner handbook item, mode-customized guide sync, first-join delivery, and interactive book command bridge. */
public final class Handbook {
    public static final ResourceLocation BOOK_ID = ResourceLocation.fromNamespaceAndPath("aibotassist", "handbook");
    public static final ResourceLocation ENTRY_WELCOME = ResourceLocation.fromNamespaceAndPath("aibotassist", "mod_intro/welcome");

    // Part 1: Mod Introduction (always visible in every game mode)
    public static final ResourceLocation CAT_MOD_INTRO = ResourceLocation.fromNamespaceAndPath("aibotassist", "mod_intro");
    public static final ResourceLocation CAT_MOD_CONFIG = ResourceLocation.fromNamespaceAndPath("aibotassist", "mod_config");

    // Part 2: Gameplay Guide (customized dynamically to the active AI Game Mode)
    public static final ResourceLocation CAT_GUIDE_MODE1 = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode1");
    public static final ResourceLocation CAT_GUIDE_MODE2 = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode2");
    public static final ResourceLocation CAT_GUIDE_MODE3_HW = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode3_hw");
    public static final ResourceLocation CAT_GUIDE_MODE3_CHIPS = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode3_chips");
    public static final ResourceLocation CAT_GUIDE_MODE4_CLUSTER = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode4_cluster");
    public static final ResourceLocation CAT_GUIDE_MODE4_INFRA = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode4_infra");
    public static final ResourceLocation CAT_GUIDE_MODE4_CHIPS = ResourceLocation.fromNamespaceAndPath("aibotassist", "guide_mode4_chips");

    private static final Set<String> VALID_UI_TARGETS = Set.of("chat", "settings", "ponder", "map", "modes", "mode_guide", "starter_done_portable");
    private static final Map<UUID, String> syncedBookState = new HashMap<>();
    private static volatile BiConsumer<ResourceLocation, ResourceLocation> clientOpener = (cat, entry) -> {};
    private static volatile IntSupplier clientTierSupplier = () -> 1;
    private static volatile BooleanSupplier clientStarterPendingSupplier = () -> false;

    private Handbook() {}

    public static void init() {
        if (Platform.isModLoaded("modonomicon")) {
            HandbookModonomicon.register();
        }
    }

    public static void setClientOpener(BiConsumer<ResourceLocation, ResourceLocation> opener) {
        clientOpener = opener == null ? (cat, entry) -> {} : opener;
    }

    public static void setClientTierSupplier(IntSupplier supplier) {
        clientTierSupplier = supplier == null ? () -> 1 : supplier;
    }

    public static void setClientStarterPendingSupplier(BooleanSupplier supplier) {
        clientStarterPendingSupplier = supplier == null ? () -> false : supplier;
    }

    public static int currentClientTier() {
        return Math.clamp(clientTierSupplier.getAsInt(), 1, 3);
    }

    public static boolean isClientStarterChoicePending() {
        return clientStarterPendingSupplier.getAsBoolean();
    }

    public static ResourceLocation modeGuideCategory(int tier) {
        return switch (Math.clamp(tier, 1, 3)) {
            case 2 -> CAT_GUIDE_MODE2;
            case 3 -> CAT_GUIDE_MODE4_CLUSTER;
            default -> CAT_GUIDE_MODE1;
        };
    }

    public static ResourceLocation workstationGuideCategory(int tier) {
        return switch (Math.clamp(tier, 1, 3)) {
            case 2 -> CAT_GUIDE_MODE2;
            case 3 -> CAT_GUIDE_MODE4_CLUSTER;
            default -> CAT_MOD_INTRO;
        };
    }

    public static boolean isModeSpecificCategory(ResourceLocation categoryId) {
        return CAT_GUIDE_MODE1.equals(categoryId)
            || CAT_GUIDE_MODE2.equals(categoryId)
            || CAT_GUIDE_MODE3_HW.equals(categoryId)
            || CAT_GUIDE_MODE3_CHIPS.equals(categoryId)
            || CAT_GUIDE_MODE4_CLUSTER.equals(categoryId)
            || CAT_GUIDE_MODE4_INFRA.equals(categoryId)
            || CAT_GUIDE_MODE4_CHIPS.equals(categoryId);
    }

    public static void openOnClient(ResourceLocation categoryId, ResourceLocation entryId) {
        clientOpener.accept(categoryId, entryId);
    }

    private static String stateKey(ServerPlayer player) {
        return SurvivalAccess.tier(player.server) + "|" + SurvivalAccess.starterChoiceVisible(player);
    }

    public static void syncTierForPlayer(ServerPlayer player) {
        if (!Platform.isModLoaded("modonomicon")) return;
        String key = stateKey(player);
        if (HandbookModonomicon.refreshForPlayer(player)) {
            syncedBookState.put(player.getUUID(), key);
        } else {
            syncedBookState.remove(player.getUUID());
        }
    }

    public static void syncTierForAll(MinecraftServer server) {
        if (!Platform.isModLoaded("modonomicon")) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String key = stateKey(player);
            if (HandbookModonomicon.refreshForPlayer(player)) {
                syncedBookState.put(player.getUUID(), key);
            } else {
                syncedBookState.remove(player.getUUID());
            }
        }
    }

    public static void tickSync(MinecraftServer server) {
        if (!Platform.isModLoaded("modonomicon")) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String key = stateKey(player);
            if (!key.equals(syncedBookState.get(player.getUUID()))) {
                if (HandbookModonomicon.refreshForPlayer(player)) {
                    syncedBookState.put(player.getUUID(), key);
                }
            }
        }
    }

    public static void leave(ServerPlayer player) {
        syncedBookState.remove(player.getUUID());
    }

    public static void clear() {
        syncedBookState.clear();
    }

    public static void grantIfFirstJoin(ServerPlayer player) {
        if (!SurvivalAccess.claimHandbookGift(player)) return;
        Item bookItem = StationBlocks.GUIDE_BOOK.get();
        boolean alreadyHas = player.getInventory().contains(new ItemStack(bookItem));
        if (!alreadyHas) {
            ItemStack book = new ItemStack(bookItem);
            if (!player.getInventory().add(book)) {
                player.drop(book, false);
            }
        }
        player.sendSystemMessage(Component.translatable("aibotassist.handbook.welcome_gift").withStyle(ChatFormatting.AQUA));
    }

    public static int sendClientUiAction(ServerPlayer player, String target) {
        if (target == null || !VALID_UI_TARGETS.contains(target)) {
            player.sendSystemMessage(Component.translatable("aibotassist.handbook.ui_invalid").withStyle(ChatFormatting.RED));
            return 0;
        }
        JsonObject packet = new JsonObject();
        packet.addProperty("action", "handbook_ui");
        packet.addProperty("target", target);
        if (NetworkManager.canPlayerReceive(player, Wire.Down.TYPE)) {
            NetworkManager.sendToPlayer(player, new Wire.Down(packet.toString()));
            return 1;
        }
        return 0;
    }

    public static final class GuideBookItem extends Item {
        public GuideBookItem(Properties properties) {
            super(properties);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (level.isClientSide) {
                openOnClient(null, null);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.aibotassist.guide_book.desc1").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("item.aibotassist.guide_book.desc2").withStyle(ChatFormatting.GRAY));
        }
    }
}

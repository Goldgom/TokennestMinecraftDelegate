package top.goldgom.aibotassist;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.klikli_dev.modonomicon.book.conditions.BookCondition;
import com.klikli_dev.modonomicon.book.conditions.context.BookConditionContext;
import com.klikli_dev.modonomicon.bookstate.BookUnlockStateManager;
import com.klikli_dev.modonomicon.data.BookConditionJsonLoader;
import com.klikli_dev.modonomicon.data.BookDataManager;
import com.klikli_dev.modonomicon.data.LoaderRegistry;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.entity.player.Player;

/** Isolated Modonomicon bridge for game-mode-conditional chapters, one-time starter choice page, and live unlock syncing. */
final class HandbookModonomicon {
    private static volatile boolean registered;

    private HandbookModonomicon() {}

    static void register() {
        if (registered) return;
        registered = true;
        LoaderRegistry.registerConditionLoader(
            GameModeCondition.TYPE,
            (BookConditionJsonLoader<GameModeCondition>) GameModeCondition::fromJson,
            GameModeCondition::fromNetwork
        );
        LoaderRegistry.registerConditionLoader(
            StarterChoicePendingCondition.TYPE,
            (BookConditionJsonLoader<StarterChoicePendingCondition>) StarterChoicePendingCondition::fromJson,
            StarterChoicePendingCondition::fromNetwork
        );
    }

    /**
     * Re-evaluates all conditions for {@link Handbook#BOOK_ID} so switching AI game modes or completing
     * the one-time starter choice immediately unlocks new content and hides old content while keeping read history.
     */
    static boolean refreshForPlayer(ServerPlayer player) {
        if (!BookDataManager.get().areBooksBuilt()) return false;
        if (BookDataManager.get().getBook(Handbook.BOOK_ID) == null) return false;
        var mgr = BookUnlockStateManager.get();
        // Trigger lazy loading of BookStatesSaveData on the server if needed.
        mgr.getBooksFor(player);
        if (mgr.saveData == null) return false;
        var states = mgr.saveData.getUnlockStates(player.getUUID());
        Set<ResourceLocation> prevRead = states.readEntries.containsKey(Handbook.BOOK_ID)
            ? new HashSet<>(states.readEntries.get(Handbook.BOOK_ID))
            : Set.of();

        states.unlockedCategories.remove(Handbook.BOOK_ID);
        states.unlockedEntries.remove(Handbook.BOOK_ID);
        states.unlockedPages.remove(Handbook.BOOK_ID);
        states.update(player);

        if (!prevRead.isEmpty()) {
            states.readEntries.computeIfAbsent(Handbook.BOOK_ID, k -> new ObjectOpenHashSet<>()).addAll(prevRead);
        }
        mgr.saveData.setDirty();
        mgr.syncFor(player);
        return true;
    }

    static final class GameModeCondition extends BookCondition {
        static final ResourceLocation TYPE = ResourceLocation.fromNamespaceAndPath("aibotassist", "game_mode");
        private final List<Integer> tiers;

        GameModeCondition(Component tooltip, List<Integer> tiers) {
            super(tooltip);
            this.tiers = List.copyOf(tiers);
        }

        public static GameModeCondition fromJson(ResourceLocation parentId, JsonObject json, HolderLookup.Provider provider) {
            var arr = GsonHelper.getAsJsonArray(json, "tiers");
            var tiers = new ArrayList<Integer>(arr.size());
            for (JsonElement el : arr) {
                int t = el.getAsInt();
                if (t >= 1 && t <= 3 && !tiers.contains(t)) tiers.add(t);
            }
            if (tiers.isEmpty()) {
                throw new IllegalArgumentException("aibotassist:game_mode condition requires at least one tier (1..3) on " + parentId);
            }
            Component tooltip = json.has("tooltip") ? tooltipFromJson(json, provider) : null;
            return new GameModeCondition(tooltip, tiers);
        }

        public static GameModeCondition fromNetwork(RegistryFriendlyByteBuf buf) {
            Component tooltip = buf.readBoolean() ? ComponentSerialization.STREAM_CODEC.decode(buf) : null;
            int count = buf.readVarInt();
            var tiers = new ArrayList<Integer>(count);
            for (int i = 0; i < count; i++) tiers.add(buf.readVarInt());
            return new GameModeCondition(tooltip, tiers);
        }

        @Override
        public ResourceLocation getType() {
            return TYPE;
        }

        @Override
        public void toNetwork(RegistryFriendlyByteBuf buffer) {
            buffer.writeBoolean(this.tooltip != null);
            if (this.tooltip != null) {
                ComponentSerialization.STREAM_CODEC.encode(buffer, this.tooltip);
            }
            buffer.writeVarInt(this.tiers.size());
            for (int t : this.tiers) buffer.writeVarInt(t);
        }

        @Override
        public boolean test(BookConditionContext context, Player player) {
            int currentTier = player instanceof ServerPlayer sp
                ? SurvivalAccess.tier(sp.server)
                : Handbook.currentClientTier();
            return this.tiers.contains(currentTier);
        }
    }

    static final class StarterChoicePendingCondition extends BookCondition {
        static final ResourceLocation TYPE = ResourceLocation.fromNamespaceAndPath("aibotassist", "starter_choice_pending");

        StarterChoicePendingCondition(Component tooltip) {
            super(tooltip);
        }

        public static StarterChoicePendingCondition fromJson(ResourceLocation parentId, JsonObject json, HolderLookup.Provider provider) {
            Component tooltip = json.has("tooltip") ? tooltipFromJson(json, provider) : null;
            return new StarterChoicePendingCondition(tooltip);
        }

        public static StarterChoicePendingCondition fromNetwork(RegistryFriendlyByteBuf buf) {
            Component tooltip = buf.readBoolean() ? ComponentSerialization.STREAM_CODEC.decode(buf) : null;
            return new StarterChoicePendingCondition(tooltip);
        }

        @Override
        public ResourceLocation getType() {
            return TYPE;
        }

        @Override
        public void toNetwork(RegistryFriendlyByteBuf buffer) {
            buffer.writeBoolean(this.tooltip != null);
            if (this.tooltip != null) {
                ComponentSerialization.STREAM_CODEC.encode(buffer, this.tooltip);
            }
        }

        @Override
        public boolean test(BookConditionContext context, Player player) {
            if (player instanceof ServerPlayer sp) {
                return SurvivalAccess.starterChoiceVisible(sp);
            }
            return Handbook.isClientStarterChoicePending();
        }
    }
}

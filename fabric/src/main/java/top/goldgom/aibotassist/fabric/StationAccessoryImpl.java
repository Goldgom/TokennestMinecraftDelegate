package top.goldgom.aibotassist.fabric;

import dev.architectury.platform.Platform;
import dev.emi.trinkets.api.TrinketsApi;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class StationAccessoryImpl {
    public static ItemStack equipped(ServerPlayer player) {
        return Platform.isModLoaded("trinkets") ? TrinketSlot.get(player) : ItemStack.EMPTY;
    }
    private static final class TrinketSlot {
        static ItemStack get(ServerPlayer player) {
            var component = TrinketsApi.getTrinketComponent(player);
            if (component.isEmpty()) return ItemStack.EMPTY;
            var hand = component.get().getInventory().get("hand");
            var slot = hand == null ? null : hand.get("wireless_terminal");
            return slot == null || slot.getContainerSize() == 0 ? ItemStack.EMPTY : slot.getItem(0);
        }
    }
}

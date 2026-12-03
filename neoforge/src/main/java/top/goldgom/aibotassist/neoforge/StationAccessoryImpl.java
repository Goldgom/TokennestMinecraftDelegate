package top.goldgom.aibotassist.neoforge;

import dev.architectury.platform.Platform;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.CuriosApi;

public final class StationAccessoryImpl {
    public static ItemStack equipped(ServerPlayer player) {
        return Platform.isModLoaded("curios") ? CuriosSlot.get(player) : ItemStack.EMPTY;
    }
    private static final class CuriosSlot {
        static ItemStack get(ServerPlayer player) {
            return CuriosApi.getCuriosInventory(player).flatMap(inv -> inv.getStacksHandler("wireless_terminal"))
                .filter(slot -> slot.getStacks().getSlots() > 0).map(slot -> slot.getStacks().getStackInSlot(0)).orElse(ItemStack.EMPTY);
        }
    }
}

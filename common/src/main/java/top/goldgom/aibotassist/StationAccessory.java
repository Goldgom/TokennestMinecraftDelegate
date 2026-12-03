package top.goldgom.aibotassist;

import dev.architectury.injectables.annotations.ExpectPlatform;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class StationAccessory {
    @ExpectPlatform
    public static ItemStack equipped(ServerPlayer player) { throw new AssertionError(); }
}

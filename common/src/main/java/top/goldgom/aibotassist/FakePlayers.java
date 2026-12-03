package top.goldgom.aibotassist;

import com.mojang.authlib.GameProfile;
import dev.architectury.injectables.annotations.ExpectPlatform;
import java.util.OptionalInt;
import net.minecraft.server.level.*;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.inventory.CraftingMenu;

public final class FakePlayers {
    private FakePlayers(){}
    public static final String WORKBENCH_ACTOR_TAG = "aibotassist_workbench_actor";

    /** A short-lived table operator needs the server-side slots, but has no client to receive an OpenScreen packet. */
    public static OptionalInt openWorkbench(ServerPlayer fake, MenuProvider provider) {
        if (provider == null || fake.containerMenu != fake.inventoryMenu) return OptionalInt.empty();
        var menu = provider.createMenu(1, fake.getInventory(), fake);
        if (menu instanceof CraftingMenu) {
            fake.containerMenu = menu;
            return OptionalInt.of(menu.containerId);
        }
        if (menu != null) menu.removed(fake);
        return OptionalInt.empty();
    }

    @ExpectPlatform
    public static ServerPlayer create(ServerLevel level,GameProfile profile){throw new AssertionError();}
}

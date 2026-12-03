package top.goldgom.aibotassist.neoforge;

import com.mojang.authlib.GameProfile;
import java.util.OptionalInt;
import net.minecraft.world.MenuProvider;
import top.goldgom.aibotassist.FakePlayers;
import net.minecraft.server.level.*;
import net.neoforged.neoforge.common.util.FakePlayer;

public final class FakePlayersImpl {
    public static ServerPlayer create(ServerLevel level,GameProfile profile){
        return new FakePlayer(level,profile){
            @Override public OptionalInt openMenu(MenuProvider provider) {
                if (getTags().contains(FakePlayers.WORKBENCH_ACTOR_TAG)) return FakePlayers.openWorkbench(this,provider);
                return super.openMenu(provider);
            }
            @Override public int requestedViewDistance(){return 2;}
        };
    }
}

package top.goldgom.aibotassist.fabric;

import com.mojang.authlib.GameProfile;
import java.util.OptionalInt;
import net.minecraft.world.MenuProvider;
import top.goldgom.aibotassist.FakePlayers;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.server.level.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;

/** No socket, login, operator grant or player-data load. */
public final class FakePlayersImpl {
    public static ServerPlayer create(ServerLevel level,GameProfile profile){return new Actor(level,profile);}
    private static final class Actor extends FakePlayer {
        Actor(ServerLevel level,GameProfile profile){super(level,profile);}
        @Override public OptionalInt openMenu(MenuProvider provider) {
            if (getTags().contains(FakePlayers.WORKBENCH_ACTOR_TAG)) return FakePlayers.openWorkbench(this,provider);
            return super.openMenu(provider);
        }
        @Override public int requestedViewDistance(){return 2;}
        @Override public boolean canHarmPlayer(Player player){return false;}
        @Override public void die(DamageSource source){}
    }
}

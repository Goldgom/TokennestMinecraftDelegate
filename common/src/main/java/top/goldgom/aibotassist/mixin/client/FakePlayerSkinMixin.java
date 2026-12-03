package top.goldgom.aibotassist.mixin.client;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.goldgom.aibotassist.FakePlayerService;

@Mixin(AbstractClientPlayer.class)
public abstract class FakePlayerSkinMixin {
    @Unique
    private static final PlayerSkin AIBOT_ROBOT_SKIN = new PlayerSkin(
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/ai_robot.png"),
        null,
        null,
        null,
        PlayerSkin.Model.WIDE,
        true
    );

    @Inject(method = "getSkin", at = @At("HEAD"), cancellable = true)
    private void aibotassist$useRobotSkin(CallbackInfoReturnable<PlayerSkin> cir) {
        AbstractClientPlayer self = (AbstractClientPlayer) (Object) this;
        if (FakePlayerService.isRobotProfile(self.getGameProfile())) {
            cir.setReturnValue(AIBOT_ROBOT_SKIN);
        }
    }
}

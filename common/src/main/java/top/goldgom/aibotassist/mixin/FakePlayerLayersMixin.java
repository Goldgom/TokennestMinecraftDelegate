package top.goldgom.aibotassist.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.goldgom.aibotassist.FakePlayerService;

@Mixin(Player.class)
public abstract class FakePlayerLayersMixin {
    @Inject(method = "isModelPartShown", at = @At("HEAD"), cancellable = true)
    private void aibotassist$showRobotArmorLayers(PlayerModelPart part, CallbackInfoReturnable<Boolean> cir) {
        Player self = (Player) (Object) this;
        if (part != PlayerModelPart.CAPE && FakePlayerService.isRobotProfile(self.getGameProfile())) {
            cir.setReturnValue(true);
        }
    }
}

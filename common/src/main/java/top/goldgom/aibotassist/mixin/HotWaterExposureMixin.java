package top.goldgom.aibotassist.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.goldgom.aibotassist.HotWaterScalding;

@Mixin(LivingEntity.class)
abstract class HotWaterExposureMixin {
    @Unique private int aibotassist$hotWaterExposure;

    @Inject(method = "tick", at = @At("TAIL"))
    private void aibotassist$tickHotWaterExposure(CallbackInfo ci) {
        LivingEntity entity = (LivingEntity) (Object) this;
        if (entity.level() instanceof ServerLevel level) {
            aibotassist$hotWaterExposure = HotWaterScalding.tickExposure(level, entity, aibotassist$hotWaterExposure);
        }
    }
}

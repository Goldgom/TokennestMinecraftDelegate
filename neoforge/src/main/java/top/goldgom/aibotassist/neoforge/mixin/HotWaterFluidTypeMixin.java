package top.goldgom.aibotassist.neoforge.mixin;

import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.goldgom.aibotassist.HotWater;

@Mixin(Entity.class)
abstract class HotWaterFluidTypeMixin {
    // NeoForge's vanilla water queries use the built-in fluid type rather than its water tag.
    @Inject(method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z",
        at = @At("RETURN"), cancellable = true)
    private void aibotassist$recognizeHotWater(TagKey<Fluid> tag, double motionScale, CallbackInfoReturnable<Boolean> cir) {
        if (tag == FluidTags.WATER && !cir.getReturnValueZ()
            && ((Entity) (Object) this).isInFluidType(HotWater.SOURCE.get().getFluidType())) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "isEyeInFluid", at = @At("RETURN"), cancellable = true)
    private void aibotassist$recognizeHotWaterAtEyes(TagKey<Fluid> tag, CallbackInfoReturnable<Boolean> cir) {
        if (tag == FluidTags.WATER && !cir.getReturnValueZ()
            && ((Entity) (Object) this).isEyeInFluidType(HotWater.SOURCE.get().getFluidType())) {
            cir.setReturnValue(true);
        }
    }
}

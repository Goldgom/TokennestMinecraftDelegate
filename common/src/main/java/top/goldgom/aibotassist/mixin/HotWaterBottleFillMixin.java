package top.goldgom.aibotassist.mixin;

import java.util.List;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BottleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.goldgom.aibotassist.HotWater;

@Mixin(BottleItem.class)
abstract class HotWaterBottleFillMixin {
    @Shadow
    protected abstract ItemStack turnBottleIntoItem(ItemStack bottleStack, Player player, ItemStack filledStack);

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void aibotassist$fillHotWaterBottle(Level level, Player player, InteractionHand hand,
                                                CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir) {
        List<AreaEffectCloud> clouds = level.getEntitiesOfClass(
            AreaEffectCloud.class,
            player.getBoundingBox().inflate(2.0),
            cloud -> cloud != null && cloud.isAlive() && cloud.getOwner() instanceof EnderDragon
        );
        if (!clouds.isEmpty()) return;

        ItemStack stack = player.getItemInHand(hand);
        ItemStack filled = HotWater.tryFillBottleFromWorld(level, player, stack,
            bottle -> turnBottleIntoItem(stack, player, bottle));
        if (filled != null) {
            cir.setReturnValue(InteractionResultHolder.sidedSuccess(filled, level.isClientSide()));
        }
    }
}

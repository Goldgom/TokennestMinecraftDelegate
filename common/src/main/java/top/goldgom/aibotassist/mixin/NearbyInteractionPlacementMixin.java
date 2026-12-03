package top.goldgom.aibotassist.mixin;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.goldgom.aibotassist.FakePlayerService;

@Mixin(BlockItem.class)
abstract class NearbyInteractionPlacementMixin {
    // Deliver the real item to the clicked block (e.g. a flower pot), but leave placement to build tasks.
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void aibotassist$skipNearbyActorPlacement(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> result) {
        var player = context.getPlayer();
        if (player != null && player.getTags().contains(FakePlayerService.INTERACTION_ACTOR_TAG))
            result.setReturnValue(InteractionResult.FAIL);
    }
}

package top.goldgom.aibotassist;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

public final class HotWaterScalding extends MobEffect {
    private static final int EXPOSURE_TICKS = 100;
    private static final int EFFECT_TICKS = 80;
    private static final int DAMAGE_INTERVAL = 40;
    private static final DeferredRegister<MobEffect> EFFECTS =
        DeferredRegister.create("aibotassist", Registries.MOB_EFFECT);
    public static final RegistrySupplier<MobEffect> SCALDING =
        EFFECTS.register("scalding", HotWaterScalding::new);

    private HotWaterScalding() {
        super(MobEffectCategory.HARMFUL, 0xD96A35);
    }

    static void register() {
        EFFECTS.register();
    }

    public static int tickExposure(ServerLevel level, LivingEntity entity, int exposure) {
        if (!entity.isAlive() || entity.fireImmune()
            || entity instanceof Player player && (player.isSpectator() || player.getAbilities().invulnerable)
            || !touchesHotWater(level, entity)) {
            return 0;
        }

        int nextExposure = Math.min(EXPOSURE_TICKS, exposure + 1);
        if (nextExposure == EXPOSURE_TICKS) {
            MobEffectInstance current = entity.getEffect(SCALDING);
            if (current == null || current.getDuration() <= DAMAGE_INTERVAL) {
                entity.addEffect(new MobEffectInstance(SCALDING, EFFECT_TICKS));
            }
        }
        return nextExposure;
    }

    private static boolean touchesHotWater(ServerLevel level, LivingEntity entity) {
        var bounds = entity.getBoundingBox().deflate(0.001);
        int minX = Mth.floor(bounds.minX), maxX = Mth.ceil(bounds.maxX);
        int minY = Mth.floor(bounds.minY), maxY = Mth.ceil(bounds.maxY);
        int minZ = Mth.floor(bounds.minZ), maxZ = Mth.ceil(bounds.maxZ);
        if (!level.hasChunksAt(minX, minZ, maxX - 1, maxZ - 1)) return false;

        var pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x < maxX; x++) {
            for (int y = minY; y < maxY; y++) {
                for (int z = minZ; z < maxZ; z++) {
                    pos.set(x, y, z);
                    var fluid = level.getFluidState(pos);
                    if (HotWater.isHotWater(fluid) && y + fluid.getHeight(level, pos) > bounds.minY) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) {
        return true;
    }

    @Override public boolean applyEffectTick(LivingEntity entity, int amplifier) {
        if (entity.level() instanceof ServerLevel level && entity.tickCount % DAMAGE_INTERVAL == 0) {
            entity.hurt(level.damageSources().hotFloor(), 1.0F);
        }
        return true;
    }
}

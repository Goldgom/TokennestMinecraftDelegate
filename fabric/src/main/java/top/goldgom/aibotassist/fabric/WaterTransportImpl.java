package top.goldgom.aibotassist.fabric;

import net.fabricmc.fabric.api.transfer.v1.fluid.FluidStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;

public final class WaterTransportImpl {
    public static boolean canConnectFluid(net.minecraft.world.level.BlockGetter level, BlockPos pos, Direction side) {
        return level instanceof net.minecraft.world.level.Level live && FluidStorage.SIDED.find(live, pos, side) != null;
    }
    public static void transfer(ServerLevel level, BlockPos pos, Direction side, boolean pull) {
        BlockPos adjacent = pos.relative(side);
        if (!level.hasChunkAt(adjacent)) return;
        var local = FluidStorage.SIDED.find(level,pos,side);
        var other = FluidStorage.SIDED.find(level,adjacent,side.getOpposite());
        if (local == null || other == null) return;
        StorageUtil.move(pull ? other : local, pull ? local : other, variant -> true, 250 * 81, null);
    }
}

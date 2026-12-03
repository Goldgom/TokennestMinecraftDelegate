package top.goldgom.aibotassist.neoforge;

import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidUtil;

public final class WaterTransportImpl {
    public static boolean canConnectFluid(net.minecraft.world.level.BlockGetter level, BlockPos pos, Direction side) {
        return level instanceof net.minecraft.world.level.Level world
            && world.getCapability(Capabilities.FluidHandler.BLOCK, pos, side) != null;
    }
    public static void transfer(ServerLevel level, BlockPos pos, Direction side, boolean pull) {
        BlockPos adjacent = pos.relative(side);
        if (!level.hasChunkAt(adjacent)) return;
        var local = level.getCapability(Capabilities.FluidHandler.BLOCK,pos,side);
        var other = level.getCapability(Capabilities.FluidHandler.BLOCK,adjacent,side.getOpposite());
        if (local == null || other == null) return;
        FluidUtil.tryFluidTransfer(pull ? local : other, pull ? other : local, 250, true);
    }
}

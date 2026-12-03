package top.goldgom.aibotassist.neoforge;

import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;

public final class UtilityPipeImpl {
    public static boolean canReceiveEnergy(net.minecraft.world.level.BlockGetter level, BlockPos target, Direction face) {
        if (!(level instanceof net.minecraft.world.level.Level world)) return false;
        var dest=world.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.BLOCK,target,face);
        return dest!=null && dest.receiveEnergy(1,true)>0;
    }
    public static int offerEnergy(ServerLevel level,BlockPos target,Direction face,int amount, boolean simulate) {
        var dest=level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.BLOCK,target,face);
        return dest==null ? 0 : dest.receiveEnergy(amount,simulate);
    }
    private UtilityPipeImpl() {}
}

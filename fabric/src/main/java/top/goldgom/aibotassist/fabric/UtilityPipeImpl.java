package top.goldgom.aibotassist.fabric;

import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;

public final class UtilityPipeImpl {
    public static boolean canReceiveEnergy(net.minecraft.world.level.BlockGetter level, BlockPos target, Direction face) {
        if (!(level instanceof net.minecraft.world.level.Level live)) return false;
        var dest=team.reborn.energy.api.EnergyStorage.SIDED.find(live,target,face);
        if(dest==null) return false;
        try(var tx=net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
            boolean accepted=dest.insert(1,tx)>0;
            tx.abort();
            return accepted;
        }
    }
    public static int offerEnergy(ServerLevel level,BlockPos target,Direction face,int amount, boolean simulate) {
        var dest=team.reborn.energy.api.EnergyStorage.SIDED.find(level,target,face);
        if(dest==null) return 0;
        try(var tx=net.fabricmc.fabric.api.transfer.v1.transaction.Transaction.openOuter()) {
            int sent=(int)dest.insert(amount,tx);
            if (simulate) tx.abort(); else tx.commit();
            return sent;
        }
    }
    private UtilityPipeImpl() {}
}

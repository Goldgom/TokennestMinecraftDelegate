package top.goldgom.aibotassist.fabric;

import java.util.*;
import net.fabricmc.fabric.api.transfer.v1.fluid.*;
import net.fabricmc.fabric.api.transfer.v1.storage.*;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.fabric.api.transfer.v1.transaction.base.SnapshotParticipant;
import net.minecraft.core.Direction;
import net.minecraft.world.level.material.Fluids;
import team.reborn.energy.api.EnergyStorage;
import top.goldgom.aibotassist.*;

final class StationPorts extends SnapshotParticipant<long[]> implements EnergyStorage {
    private final StationEntity port;
    private StationPorts(StationEntity port) { this.port = port; }
    static void register() {
        EnergyStorage.SIDED.registerForBlockEntity((s, side) -> (s.getBlockState().is(StationBlocks.POWER.get()) || s.getBlockState().is(StationBlocks.ENERGY_PIPE.get()) && (side==null || side!=s.getBlockState().getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING))) ? new StationPorts(s) : null, StationBlocks.ENTITY.get());
        FluidStorage.SIDED.registerForBlockEntity((s, side) ->
            s.fluidFace(side,true) || s.fluidFace(side,false) ? new WaterStorage(s, side) : null, StationBlocks.ENTITY.get());
    }
    @Override public long insert(long max, TransactionContext tx) {
        if (max < 0) throw new IllegalArgumentException("negative transfer");
        int req = (int) Math.min(Integer.MAX_VALUE, max);
        int amount = port.receiveExternalEnergy(req, true);
        if (amount > 0) {
            updateSnapshots(tx);
            port.receiveExternalEnergy(amount, false);
        }
        return amount;
    }
    @Override public long extract(long max, TransactionContext tx) { return 0; }
    @Override public boolean supportsExtraction() { return false; }
    @Override public long getAmount() { return port.stored(); }
    @Override public long getCapacity() { return port.capacity(); }
    @Override protected long[] createSnapshot() { return port.createTransferSnapshot(); }
    @Override protected void readSnapshot(long[] snap) { port.restoreTransferSnapshot(snap); }
    @Override protected void onFinalCommit() { port.setChanged(); }

    private static final class WaterStorage extends SnapshotParticipant<long[]> implements Storage<FluidVariant> {
        private final StationEntity tank;
        private final Direction side;
        WaterStorage(StationEntity tank, Direction side) { this.tank = tank; this.side = side; }
        @Override public boolean supportsInsertion() { return tank.fluidFace(side, true); }
        @Override public boolean supportsExtraction() { return tank.fluidFace(side, false); }
        @Override public long insert(FluidVariant variant, long max, TransactionContext tx) { return transfer(variant,max,tx,true); }
        @Override public long extract(FluidVariant variant, long max, TransactionContext tx) { return transfer(variant,max,tx,false); }
        private long transfer(FluidVariant variant, long max, TransactionContext tx, boolean input) {
            StoragePreconditions.notNegative(max);
            boolean hot = variant.equals(FluidVariant.of(HotWater.SOURCE.get()));
            if (!hot && !variant.equals(FluidVariant.of(Fluids.WATER))) return 0;
            if (!tank.fluidFace(side,input)) return 0;
            int req = (int) Math.min(Integer.MAX_VALUE, max);
            int amount = tank.transferExternalFluid(hot, req, input, true);
            if (amount > 0) {
                updateSnapshots(tx);
                tank.transferExternalFluid(hot, amount, input, false);
            }
            return amount;
        }
        @Override protected long[] createSnapshot() { return tank.createTransferSnapshot(); }
        @Override protected void readSnapshot(long[] state) { tank.restoreTransferSnapshot(state); }

        @Override public Iterator<StorageView<FluidVariant>> iterator() {
            List<StorageView<FluidVariant>> views = new ArrayList<>(2);
            if (tank.getBlockState().is(StationBlocks.COOLANT.get()) || tank.fluid(true) == 0) views.add(view(false));
            if (tank.getBlockState().is(StationBlocks.COOLANT.get()) || tank.fluid(true) > 0) views.add(view(true));
            return views.iterator();
        }
        private StorageView<FluidVariant> view(boolean hot) {
            return new StorageView<>() {
                public boolean isResourceBlank() { return getAmount() == 0; }
                public FluidVariant getResource() { return isResourceBlank() ? FluidVariant.blank() : FluidVariant.of(hot ? HotWater.SOURCE.get() : Fluids.WATER); }
                public long getAmount() { return tank.fluid(hot); }
                public long getCapacity() { return tank.fluidCapacity(); }
                public long extract(FluidVariant variant, long max, TransactionContext tx) {
                    return variant.equals(getResource()) ? WaterStorage.this.extract(variant,max,tx) : 0;
                }
            };
        }
    }
}

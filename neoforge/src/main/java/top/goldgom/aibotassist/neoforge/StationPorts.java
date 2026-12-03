package top.goldgom.aibotassist.neoforge;

import net.neoforged.neoforge.capabilities.*;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.minecraft.core.Direction;
import net.minecraft.world.level.material.Fluids;
import top.goldgom.aibotassist.*;

record StationPorts(StationEntity port, Direction side) implements IFluidHandler {
    static void register(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, StationBlocks.ENTITY.get(),
            (s, side) -> (s.getBlockState().is(StationBlocks.POWER.get()) || s.getBlockState().is(StationBlocks.ENERGY_PIPE.get()) && (side==null || side!=s.getBlockState().getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING))) ? new PowerInput(s) : null);
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, StationBlocks.ENTITY.get(),
            (s,side) -> s.getBlockState().is(StationBlocks.EXCHANGE.get())
                ? new ExchangeItemHandler(s)
                : (s.getBlockState().is(StationBlocks.GENERATOR.get())
                    ? new net.neoforged.neoforge.items.wrapper.InvWrapper(s) : null));
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, StationBlocks.ENTITY.get(),
            (s, side) -> s.fluidFace(side,true) || s.fluidFace(side,false) ? new StationPorts(s,side) : null);
    }
    private static final class ExchangeItemHandler extends net.neoforged.neoforge.items.wrapper.InvWrapper {
        private final StationEntity exchange;
        ExchangeItemHandler(StationEntity exchange) { super(exchange); this.exchange = exchange; }
        @Override public net.minecraft.world.item.ItemStack insertItem(int slot, net.minecraft.world.item.ItemStack stack, boolean simulate) {
            if (stack.isEmpty()) return net.minecraft.world.item.ItemStack.EMPTY;
            int quota = exchange.claimExchangeQuota(stack.getCount(), true, true);
            if (quota <= 0) return stack;
            var allowedPart = stack.copyWithCount(quota);
            var leftoverPart = super.insertItem(slot, allowedPart, simulate);
            int inserted = quota - leftoverPart.getCount();
            if (!simulate && inserted > 0) exchange.claimExchangeQuota(inserted, true, false);
            if (inserted <= 0) return stack;
            return stack.copyWithCount(stack.getCount() - inserted);
        }
        @Override public net.minecraft.world.item.ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (amount <= 0) return net.minecraft.world.item.ItemStack.EMPTY;
            int quota = exchange.claimExchangeQuota(amount, false, true);
            if (quota <= 0) return net.minecraft.world.item.ItemStack.EMPTY;
            var extracted = super.extractItem(slot, quota, simulate);
            if (!simulate && !extracted.isEmpty()) exchange.claimExchangeQuota(extracted.getCount(), false, false);
            return extracted;
        }
    }
    private record PowerInput(StationEntity port) implements IEnergyStorage {
        public int receiveEnergy(int max, boolean simulate) {
            if (max <= 0) return 0;
            return port.receiveExternalEnergy(max, simulate);
        }
        public int extractEnergy(int max, boolean simulate) { return 0; }
        public int getEnergyStored() { return port.stored(); }
        public int getMaxEnergyStored() { return port.capacity(); }
        public boolean canExtract() { return false; }
        public boolean canReceive() { return true; }
    }

    public int getTanks() { return port.getBlockState().is(StationBlocks.COOLANT.get()) ? 2 : 1; }
    public FluidStack getFluidInTank(int tank) {
        if (tank < 0 || tank >= getTanks()) return FluidStack.EMPTY;
        boolean hot = getTanks() == 2 ? tank == 1 : port.fluid(true) > 0;
        return stack(hot,port.fluid(hot)/81);
    }
    private FluidStack stack(boolean hot, int amount) {
        return amount == 0 ? FluidStack.EMPTY : new FluidStack(hot ? HotWater.SOURCE.get() : Fluids.WATER,amount);
    }
    public int getTankCapacity(int tank) { return tank >= 0 && tank < getTanks() ? port.fluidCapacity()/81 : 0; }
    public boolean isFluidValid(int tank, FluidStack fluid) {
        if (tank < 0 || tank >= getTanks() || !fluid.getComponentsPatch().isEmpty() || fluid.isEmpty()) return false;
        if (getTanks() == 2) return tank == 0 ? fluid.is(Fluids.WATER) : fluid.is(HotWater.SOURCE.get());
        return fluid.is(Fluids.WATER) || fluid.is(HotWater.SOURCE.get());
    }
    public int fill(FluidStack fluid, FluidAction action) {
        boolean hot = fluid.is(HotWater.SOURCE.get());
        if (!isFluidValid(0,fluid) || !port.fluidFace(side,true) || !port.accepts(hot)) return 0;
        int reqDroplets = Math.toIntExact(Math.min((long) Integer.MAX_VALUE / 81, fluid.getAmount()) * 81L);
        int transferredDroplets = port.transferExternalFluid(hot, reqDroplets, true, true);
        int wholeMb = transferredDroplets / 81;
        if (wholeMb > 0 && action.execute()) {
            port.transferExternalFluid(hot, wholeMb * 81, true, false);
        }
        return wholeMb;
    }
    public FluidStack drain(FluidStack fluid, FluidAction action) {
        boolean hot = fluid.is(HotWater.SOURCE.get());
        if (fluid.isEmpty() || !fluid.getComponentsPatch().isEmpty() || (!hot && !fluid.is(Fluids.WATER)) || !port.fluidFace(side,false) || !port.canDrain(hot)) return FluidStack.EMPTY;
        int reqDroplets = Math.toIntExact(Math.min((long) Integer.MAX_VALUE / 81, fluid.getAmount()) * 81L);
        int transferredDroplets = port.transferExternalFluid(hot, reqDroplets, false, true);
        int wholeMb = transferredDroplets / 81;
        if (wholeMb > 0 && action.execute()) {
            port.transferExternalFluid(hot, wholeMb * 81, false, false);
        }
        return stack(hot, wholeMb);
    }
    public FluidStack drain(int max, FluidAction action) {
        if (max <= 0) return FluidStack.EMPTY;
        return drain(stack(port.fluid(true)>0,max),action);
    }
}

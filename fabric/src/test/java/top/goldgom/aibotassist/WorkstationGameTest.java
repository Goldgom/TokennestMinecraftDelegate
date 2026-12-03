package top.goldgom.aibotassist;

import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.fabricmc.fabric.api.transfer.v1.fluid.*;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import team.reborn.energy.api.EnergyStorage;

public class WorkstationGameTest implements FabricGameTest {
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void executorHardware(GameTestHelper t) { top.goldgom.aibotassist.test.ExecutorHardwareScenario.run(t); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void survivalCrafting(GameTestHelper test) { top.goldgom.aibotassist.test.CraftingScenario.run(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void agentWorkstationBlueprint(GameTestHelper test) { top.goldgom.aibotassist.test.WorkstationAssemblyScenario.run(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,timeoutTicks=550)
    public void remoteStationChunks(GameTestHelper test) { top.goldgom.aibotassist.test.StationChunkScenario.run(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void standaloneHardware(GameTestHelper test) { top.goldgom.aibotassist.test.HardwareScenario.run(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void hotWaterCauldronBottleAndAdvancement(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.cauldronBottleDispenserAndAdvancement(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 580)
    public void hotWaterConnectedCoolingAndHeatSources(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.connectedCoolingAndHeatSources(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 280)
    public void hotWaterFlowAndScalding(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.flowingWaterAndScalding(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void hotWaterVanillaInteractions(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.vanillaWaterInteractions(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void computeCluster(GameTestHelper test) { ClusterGameScenario.run(test); }
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 560)
    public void waterTransportAndCooling(GameTestHelper test) {
        var front = Direction.SOUTH;
        var terminalPos = new BlockPos(3, 1, 4);
        var powerPos = StationEntity.powerPos(terminalPos, front);
        var coolantPos = StationEntity.coolantPos(terminalPos, front);
        var pool = coolantPos.east(2);
        var icePool = pool.south(3);
        var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        StationEntity.placeStructure(test.getLevel(), test.absolutePos(terminalPos), front, true);
        var terminal = (StationEntity)test.getBlockEntity(terminalPos);
        var coolant = (StationEntity)test.getBlockEntity(coolantPos);
        ((StationEntity)test.getBlockEntity(powerPos)).insert(80);
        coolant.changeFluid(true, StationEntity.BUCKET - 810); // 990 mB from earlier use
        for (var basin : java.util.List.of(pool, icePool)) {
            test.setBlock(basin.below(), Blocks.STONE);
            for (var side : Direction.Plane.HORIZONTAL) test.setBlock(basin.relative(side), Blocks.STONE);
        }
        test.setBlock(icePool.below(), Blocks.PACKED_ICE);
        test.setBlock(icePool, HotWater.BLOCK.get());
        test.setBlock(pool, Blocks.WATER);
        test.setBlock(pool.above(), StationBlocks.EXTRACTOR.get().defaultBlockState().setValue(facing, Direction.WEST));
        test.setBlock(pool.above().west(), StationBlocks.PIPE.get().defaultBlockState().setValue(facing, Direction.WEST));
        test.setBlock(coolantPos.above(), StationBlocks.PIPE.get().defaultBlockState().setValue(facing, Direction.DOWN));
        test.runAtTickTime(45, () -> {
            test.assertTrue(coolant.fluid(false) == StationEntity.BUCKET && test.getBlockState(pool).isAir(), "Initial bucket did not reach the cooling port");
            test.assertTrue(terminal.supply(2).isEmpty() && terminal.power(1,true).isEmpty() && coolant.fluid(true) == StationEntity.BUCKET, "Workstation did not return heated water");
            test.setBlock(pool.west(), StationBlocks.PUMP.get().defaultBlockState().setValue(facing, Direction.EAST));
        });
        test.runAtTickTime(120, () -> {
            test.assertTrue(test.getBlockState(icePool).is(Blocks.WATER), "Cold surface did not accelerate cooling");
            test.assertTrue(test.getBlockState(pool).is(HotWater.BLOCK.get()) && coolant.fluid(true) == 0, "Hot discharge did not stay in basin to cool");
        });
        test.runAtTickTime(530, () -> {
            test.assertTrue(test.getBlockState(pool).isAir() && coolant.fluid(false) == 2 * StationEntity.BUCKET - 810,
                "Recovered bucket did not return through extractor and pipes");
            test.succeed();
        });
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void hardModeAccessAndCreativeTerminalBypassesSetup(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        var config = SurvivalAccess.settings(player.server);
        int oldTier = config.tier;
        try {
            config.tier = 3;
            var inventory = player.getInventory();
            test.assertTrue(!SurvivalAccess.denial(player).isEmpty() && SurvivalAccess.strict(player), "Unarmed Tier 3 player should require station");
            inventory.setItem(0, new ItemStack(StationBlocks.CREATIVE_REMOTE.get()));
            test.assertTrue(SurvivalAccess.hasCreativeTerminal(player) && SurvivalAccess.denial(player).isEmpty() && !SurvivalAccess.strict(player),
                "Creative portable terminal did not grant immediate full-spec access");
            inventory.setItem(0, ItemStack.EMPTY);

        } finally { config.tier = oldTier; player.server.getPlayerList().remove(player); }
        test.succeed();
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void stationRequiresSuppliesAndTools(GameTestHelper test) {
        var front = Direction.SOUTH;
        var p = new BlockPos(3, 1, 4);
        test.setBlock(p, StationBlocks.TERMINAL.get().defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, front));
        var incompleteTerminal = (StationEntity)test.getBlockEntity(p);
        test.assertTrue(!incompleteTerminal.supply(2).isEmpty(), "Incomplete structure accepted");
        StationEntity.placeStructure(test.getLevel(), test.absolutePos(p), front, true);
        var terminal = (StationEntity)test.getBlockEntity(p);
        test.assertTrue(terminal.wireless(), "Roof wireless spire was not recognized");

        var powerBlockPos = StationEntity.powerPos(p, front);
        var coolantBlockPos = StationEntity.coolantPos(p, front);
        var power = EnergyStorage.SIDED.find(test.getLevel(),test.absolutePos(powerBlockPos),Direction.EAST);
        var water = FluidStorage.SIDED.find(test.getLevel(),test.absolutePos(coolantBlockPos),Direction.UP);
        test.assertTrue(power != null && water != null, "Ports unavailable");
        try (var tx = Transaction.openOuter()) { power.insert(80,tx); }
        test.assertTrue(power.getAmount() == 0, "Rolled-back power persisted");
        try (var tx = Transaction.openOuter()) { power.insert(80,tx); tx.commit(); }
        test.assertTrue(!terminal.supply(2).isEmpty() && power.getAmount() == 80, "Missing water consumed energy");
        try (var tx = Transaction.openOuter()) {
            test.assertTrue(water.insert(FluidVariant.of(Fluids.LAVA),810,tx) == 0, "Lava accepted as coolant");
            test.assertTrue(water.insert(FluidVariant.of(Fluids.WATER),810,tx) == 810, "Water transfer failed");
            tx.commit();
        }
        test.assertTrue(terminal.supply(2).isEmpty() && terminal.consumeLoad(100).isEmpty() && power.getAmount() == 0, "Supplied workstation failed");
        var hot = FluidVariant.of(HotWater.SOURCE.get());
        var coolant = (StationEntity)test.getBlockEntity(coolantBlockPos);
        var side = FluidStorage.SIDED.find(test.getLevel(),test.absolutePos(coolantBlockPos),Direction.EAST);
        try (var tx = Transaction.openOuter()) {
            water.insert(FluidVariant.of(Fluids.WATER), 33, tx);
            try (var nested = tx.openNested()) {
                test.assertTrue(side.extract(hot, 81, nested) == 81, "Side extraction failed");
                nested.commit();
            }
        }
        test.assertTrue(coolant.fluid(false) == 0 && coolant.fluid(true) == 810, "Rolled-back nested transfers changed tank contents");
        try (var tx = Transaction.openOuter()) {
            test.assertTrue(water.extract(hot,811,tx) == 810, "Water consumption and hot return differ");
        }
        try (var tx = Transaction.openOuter()) {
            test.assertTrue(water.extract(hot,811,tx) == 810 && water.extract(hot,1,tx) == 0, "Rollback or extraction duplicated hot water");
            tx.commit();
        }
        test.assertTrue(terminal.supply(3).isEmpty(), "Powered and cooled hard-mode server did not come online without a model data card");

        // Link a standalone 3x3x3 AI Execution Unit via wireless and verify tools + drones resolve from Execution Unit
        var execRel = p.above(8);
        var execAbs = test.absolutePos(execRel);
        StationEntity.placeExecutionUnit(test.getLevel(), execAbs, front, true);
        ((StationEntity) test.getLevel().getBlockEntity(StationEntity.executorPowerPos(execAbs, front))).insert(4000);
        var exec = (StationEntity) test.getLevel().getBlockEntity(execAbs);
        var tools = java.util.List.of(Items.IRON_PICKAXE, Items.IRON_AXE, Items.IRON_SHOVEL, Items.IRON_HOE, Items.IRON_SWORD);
        for (int i = 0; i < tools.size(); i++) exec.setItem(i + 1, new ItemStack(tools.get(i)));
        exec.executorDroneBays().getFirst().setItem(0, new ItemStack(StationBlocks.DRONE.get(), 8));
        test.assertTrue(terminal.linkedExecutors().contains(exec) && terminal.droneCount(1) == 8,
            "Wireless AI Execution Unit did not link drones to server: termGrade=" + terminal.grade()
                + " termWl=" + terminal.wireless() + " execGrade=" + exec.executorGrade()
                + " execWl=" + exec.wireless() + " execSupply=" + exec.executorSupply(false)
                + " linked=" + terminal.linkedExecutors().size() + " drones=" + terminal.droneCount(1));
        test.assertTrue(terminal.miningTool(Blocks.DIAMOND_ORE.defaultBlockState()).is(Items.IRON_PICKAXE), "Incorrect mining tool from Execution Unit");
        test.assertTrue(terminal.miningTool(Blocks.OAK_LOG.defaultBlockState()).is(Items.IRON_AXE), "Incorrect wood tool from Execution Unit");
        coolant.changeFluid(true, coolant.fluidCapacity());
        coolant.changeFluid(false, 810);
        try (var tx = Transaction.openOuter()) { power.insert(80, tx); tx.commit(); }
        test.runAtTickTime(25, () -> {
            test.assertTrue(!terminal.supply(3).isEmpty() && power.getAmount() == 80 && coolant.fluid(false) == 810,
                "Full hot tank consumed power or coolant");
            try (var tx = Transaction.openOuter()) { side.extract(hot, 810, tx); tx.commit(); }
            test.assertTrue(terminal.supply(3).isEmpty() && terminal.consumeLoad(100).isEmpty() && power.getAmount() == 0 && coolant.fluid(false) == 0
                && coolant.fluid(true) == coolant.fluidCapacity(), "Workstation did not resume after draining");
            test.succeed();
        });
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void flexibleShellPortsAndRollbackSafeRateLimits(GameTestHelper test) {
        var front = Direction.EAST;
        var rel = new BlockPos(2, 1, 2);
        var abs = test.absolutePos(rel);
        var level = test.getLevel();
        StationEntity.placeStructure(level, abs, front, 1, false);
        var rack = (StationEntity) level.getBlockEntity(abs);

        // Move all 3 ports onto non-default shell slots
        level.setBlockAndUpdate(StationEntity.powerPos(abs, front), StationBlocks.CASING.get().defaultBlockState());
        level.setBlockAndUpdate(StationEntity.coolantPos(abs, front), StationBlocks.COLUMN.get().defaultBlockState());
        level.setBlockAndUpdate(rack.portsOfType(1, StationBlocks.EXCHANGE.get()).getFirst().getBlockPos(), StationBlocks.GLASS.get().defaultBlockState());
        test.assertTrue(rack.grade() == 0, "Missing ports should not form");

        var pPos = StationEntity.offset(abs, front, -2, 1, 2);
        var cPos = StationEntity.offset(abs, front, -1, 2, 2);
        var ePos = StationEntity.offset(abs, front, 1, 2, 2);
        level.setBlockAndUpdate(pPos, StationBlocks.POWER.get().defaultBlockState());
        level.setBlockAndUpdate(cPos, StationBlocks.COOLANT.get().defaultBlockState());
        level.setBlockAndUpdate(ePos, StationBlocks.EXCHANGE.get().defaultBlockState());
        test.assertTrue(rack.grade() == 1, "Relocated ports on arbitrary shell slots did not form Grade 1");

        var power = EnergyStorage.SIDED.find(level, pPos, Direction.UP);
        var water = FluidStorage.SIDED.find(level, cPos, Direction.UP);
        // Aborted outer transaction must NOT consume the port's 1600 FE/s quota!
        try (var aborted = Transaction.openOuter()) {
            test.assertTrue(power.insert(5000, aborted) == 1600, "Power port should cap at 1600 FE/s");
        }
        try (var committed = Transaction.openOuter()) {
            test.assertTrue(power.insert(5000, committed) == 1600, "Rolled-back transaction leaked rate-limit quota");
            test.assertTrue(power.insert(100, committed) == 0, "Power port exceeded 1600 FE/s");
            test.assertTrue(water.insert(FluidVariant.of(Fluids.WATER), StationEntity.BUCKET, committed) == 250 * 81,
                "Coolant port did not clamp single op to 250 mB");
            committed.commit();
        }
        test.assertTrue(rack.consumeLoad(100).isEmpty(), "Relocated ports did not supply rack load");

        StationEntity.placeStructure(level, abs, front, 3, false);
        test.assertTrue(rack.grade() == 3, "Grade 3 default ports did not form");
        level.setBlockAndUpdate(StationEntity.offset(abs, front, -2, 0, 4), StationBlocks.CASING.get().defaultBlockState());
        test.assertTrue(rack.grade() == 2, "Removing one of Grade 3's 4 power ports did not step down to Grade 2");
        test.succeed();
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "robot_equipment", timeoutTicks = 120)
    public void executionUnitLinksAndAnimatedRobotFakePlayer(GameTestHelper test) {
        top.goldgom.aibotassist.test.RobotEquipmentScenario.run(test, connection -> {});
    }
}

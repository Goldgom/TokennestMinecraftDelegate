package top.goldgom.aibotassist.coolingtest;

import top.goldgom.aibotassist.HotWater;
import top.goldgom.aibotassist.StationBlocks;
import top.goldgom.aibotassist.StationEntity;
import top.goldgom.aibotassist.SurvivalAccess;

import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.*;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.*;

@Mod("aibotassist_cooling_test")
@GameTestHolder("aibotassist_cooling_test")
@PrefixGameTestTemplate(false)
public class CoolingGameTest {
    @GameTest(template = "empty", batch = "robot_equipment", timeoutTicks = 120)
    public static void robotEquipment(GameTestHelper test) {
        top.goldgom.aibotassist.test.RobotEquipmentScenario.run(test, net.neoforged.neoforge.network.registration.NetworkRegistry::configureMockConnection);
    }

    @GameTest(template = "empty", timeoutTicks = 180)
    public static void executorLogisticalTransporter(GameTestHelper test) {
        if (ModList.get().isLoaded("mekanism")) ExecutorNetworkScenario.transporter(test); else test.succeed();
    }
    @GameTest(template = "empty", timeoutTicks = 120)
    public static void executorQioNetwork(GameTestHelper test) {
        if (ModList.get().isLoaded("mekanism")) ExecutorNetworkScenario.qio(test); else test.succeed();
    }
    @GameTest(template = "empty")
    public static void executorHardware(GameTestHelper t) { top.goldgom.aibotassist.test.ExecutorHardwareScenario.run(t); }
    @GameTest(template = "empty", timeoutTicks = 240)
    public static void executorMeNetwork(GameTestHelper test) {
        if (ModList.get().isLoaded("ae2")) ExecutorNetworkScenario.me(test); else test.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 240)
    public static void executorCreateLogistics(GameTestHelper test) {
        if (ModList.get().isLoaded("create")) ExecutorNetworkScenario.create(test); else test.succeed();
    }
    @GameTest(template = "empty")
    public static void hotWaterCauldronBottleAndAdvancement(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.cauldronBottleDispenserAndAdvancement(test); }
    @GameTest(template = "empty", timeoutTicks = 580)
    public static void hotWaterConnectedCoolingAndHeatSources(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.connectedCoolingAndHeatSources(test); }
    @GameTest(template = "empty", timeoutTicks = 280)
    public static void hotWaterFlowAndScalding(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.flowingWaterAndScalding(test); }
    @GameTest(template = "empty")
    public static void hotWaterVanillaInteractions(GameTestHelper test) { top.goldgom.aibotassist.test.HotWaterScenario.vanillaWaterInteractions(test); }
    @GameTest(template = "empty")
    public static void survivalCrafting(GameTestHelper test) { top.goldgom.aibotassist.test.CraftingScenario.run(test); }
    @GameTest(template = "empty")
    public static void agentWorkstationBlueprint(GameTestHelper test) { top.goldgom.aibotassist.test.WorkstationAssemblyScenario.run(test); }
    @GameTest(template = "empty")
    public static void standaloneHardware(GameTestHelper test) { top.goldgom.aibotassist.test.HardwareScenario.run(test); }
    @GameTest(template = "empty",timeoutTicks=550)
    public static void remoteStationChunks(GameTestHelper test) { top.goldgom.aibotassist.test.StationChunkScenario.run(test); }
    @GameTest(template = "empty")
    public static void upgradedWorkstation(GameTestHelper test) {
        var level=test.getLevel(); var front=Direction.WEST;
        var pos=test.absolutePos(new BlockPos(2,30,2));
        try {
            StationEntity.placeStructure(level,pos,front,false);
            var rack=(StationEntity)level.getBlockEntity(pos);
            StationEntity.placeStructure(level,pos,front,2,false);
            test.assertTrue(rack.grade()==2,"Rotated intermediate rack incomplete");
            StationEntity.placeStructure(level,pos,front,3,false);
            level.setBlockAndUpdate(StationEntity.offset(pos,front,-2,2,5),StationBlocks.INTERFACE.get().defaultBlockState());
            test.assertTrue(rack.grade()==3,"Advanced rack did not accept a data interface");
            var port=(StationEntity)level.getBlockEntity(StationEntity.powerPos(pos,front));
            var coolant=(StationEntity)level.getBlockEntity(StationEntity.coolantPos(pos,front));
            port.insert(5120);coolant.changeFluid(false,640*81);
            test.assertTrue(rack.supply(3).isEmpty() && port.stored()==5120 && coolant.fluid(false)==640*81,"Admission should not prepay a full rack");
        } finally {
            for(var part : StationEntity.blueprintForGrade(front,3)) level.removeBlock(StationEntity.offset(pos,front,part.side(),part.up(),part.depth()),false);
        }
        test.succeed();
    }
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void mechanicalPumpDrainsHotWater(GameTestHelper test) {
        if (!ModList.get().isLoaded("create")) { test.succeed(); return; }
        var pump = new BlockPos(2, 1, 1);
        var port = pump.west();
        var output = pump.east();
        var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        var axis = net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS;
        test.setBlock(port, StationBlocks.COOLANT.get());
        var coolant = (StationEntity)test.getBlockEntity(port);
        coolant.changeFluid(true, StationEntity.BUCKET);
        test.setBlock(output, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:fluid_tank")));
        test.setBlock(pump, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:mechanical_pump")).defaultBlockState().setValue(facing, Direction.EAST));
        test.setBlock(pump.above(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:cogwheel")).defaultBlockState().setValue(axis, Direction.Axis.X));
        test.setBlock(port.above(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState().setValue(facing, Direction.EAST));
        test.succeedWhen(() -> {
            var tank = test.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, test.absolutePos(output), Direction.UP);
            test.assertTrue(tank != null && tank.getFluidInTank(0).is(HotWater.SOURCE.get()) && tank.getFluidInTank(0).getAmount() == 1000
                && coolant.fluid(true) == 0, "Driven mechanical pump did not deliver a bucket of hot water");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 300)
    public static void electricPumpSuppliesColdWater(GameTestHelper test) {
        if (!ModList.get().isLoaded("mekanism")) { test.succeed(); return; }
        var pump = new BlockPos(1, 1, 1);
        for (var side : Direction.Plane.HORIZONTAL) test.setBlock(pump.below().relative(side), net.minecraft.world.level.block.Blocks.STONE);
        test.setBlock(pump.below(), net.minecraft.world.level.block.Blocks.WATER);
        test.setBlock(pump, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mekanism:electric_pump")));
        test.setBlock(pump.above(), StationBlocks.COOLANT.get());
        for (var side : Direction.values()) {
            var power = test.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, test.absolutePos(pump), side);
            if (power != null && power.receiveEnergy(100_000, false) > 0) break;
        }
        var coolant = (StationEntity)test.getBlockEntity(pump.above());
        test.succeedWhen(() -> test.assertTrue(coolant.fluid(false) >= StationEntity.BUCKET, "Electric pump did not supply water to the cooling port"));
    }

    @GameTest(template = "empty")
    public static void machineFluidExchange(GameTestHelper test) {
        var level = test.getLevel();
        var position = new BlockPos(1,1,1);
        test.setBlock(position, StationBlocks.COOLANT.get());
        var tank = (StationEntity)test.getBlockEntity(position);
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK,test.absolutePos(position),Direction.UP);
        test.assertTrue(port != null && port.getTanks() == 2, "Cooling port capability missing");
        tank.changeFluid(true,StationEntity.BUCKET);
        test.assertTrue(port.drain(1000,FluidAction.SIMULATE).is(HotWater.SOURCE.get()) && tank.fluid(true) == StationEntity.BUCKET, "Hot water simulation changed the tank");
        var type = HotWater.SOURCE.get().getFluidType();
        test.assertTrue(ResourceLocation.parse("aibotassist:hot_water").equals(net.neoforged.neoforge.registries.NeoForgeRegistries.FLUID_TYPES.getKey(type))
            && HotWater.FLOWING.get().getFluidType() == type, "Hot water type was not registered");
        var recipes = level.getRecipeManager();
        boolean hide = ModList.get().isLoaded("create") || ModList.get().isLoaded("mekanism");
        for (var name : java.util.List.of("water_pump","water_extractor","fluid_pipe"))
            test.assertTrue(recipes.byKey(ResourceLocation.parse("aibotassist:"+name)).isEmpty() == hide, "Incorrect recipe visibility: "+name);
        for (var mod : java.util.List.of("create","mekanism")) {
            if (!ModList.get().isLoaded(mod)) continue;
            var id = ResourceLocation.parse(mod.equals("create") ? "create:fluid_tank" : "mekanism:basic_fluid_tank");
            var recipe = ResourceLocation.parse("aibotassist:compat/"+mod+"/cool_hot_water");
            test.assertTrue(recipes.byKey(recipe).isPresent(), "Missing cooling recipe "+recipe);
            var pos = position.east();
            test.setBlock(pos,BuiltInRegistries.BLOCK.get(id));
            var external = level.getCapability(Capabilities.FluidHandler.BLOCK,test.absolutePos(pos),Direction.UP);
            test.assertTrue(external != null, "Missing tank capability "+id);
            test.assertTrue(FluidUtil.tryFluidTransfer(external,port,250,true).is(HotWater.SOURCE.get()), "Cannot extract hot water into "+id);
            var supply = level.getCapability(Capabilities.FluidHandler.BLOCK,test.absolutePos(pos),Direction.DOWN);
            test.assertTrue(supply != null && supply.drain(new FluidStack(HotWater.SOURCE.get(),250), FluidAction.EXECUTE).getAmount() == 250,
                "Cannot recover hot water from "+id);
            test.assertTrue(external.fill(new FluidStack(Fluids.WATER,250),FluidAction.EXECUTE) == 250, "Cannot fill external tank");
            test.assertTrue(supply != null && FluidUtil.tryFluidTransfer(port,supply,250,true).getAmount() == 250, "Cannot supply cooling port from "+id);
            test.setBlock(pos,net.minecraft.world.level.block.Blocks.AIR);
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void multiblockClusterTabAndCreativePortableTerminal(GameTestHelper test) {
        var tab = StationBlocks.MACHINES_TAB.get();
        test.assertTrue(tab != null && tab.getIconItem().is(StationBlocks.TERMINAL.get().asItem()), "Dedicated machines creative tab missing");

        var front = Direction.NORTH;
        var termRel = new BlockPos(3, 0, 0);
        var termAbs = test.absolutePos(termRel);
        StationEntity.placeStructure(test.getLevel(), termAbs, front, true);
        var terminal = (StationEntity)test.getBlockEntity(termRel);
        test.assertTrue(terminal != null && terminal.wireless(), "Workstation with wireless spire not recognized");

        // Removing central matrix_core must fail structure check with specific coordinate/block diagnostic
        var coreRel = new BlockPos(3, 1, 1);
        test.setBlock(coreRel, net.minecraft.world.level.block.Blocks.AIR);
        String missingMsg = terminal.supply(2);
        test.assertTrue(!missingMsg.isEmpty(), "Structure without matrix_core should be rejected");
        test.setBlock(coreRel, StationBlocks.CORE.get());

        var powerRel = StationEntity.powerPos(termRel, front);
        var coolantRel = StationEntity.coolantPos(termRel, front);
        ((StationEntity)test.getBlockEntity(powerRel)).insert(160);
        ((StationEntity)test.getBlockEntity(coolantRel)).changeFluid(false, 1620);
        test.assertTrue(terminal.supply(2).isEmpty(), "Complete supplied workstation rejected: " + terminal.supply(2));

        // Verify dynamic 6-way connection state on data_link & fluid_pipe
        var ifacePos = StationEntity.offset(termRel, front, -2, 1, 1);
        var cablePos = ifacePos.east();
        test.setBlock(ifacePos, StationBlocks.INTERFACE.get());
        test.setBlock(cablePos, StationBlocks.DATA_PIPE.get());
        var cableState = test.getBlockState(cablePos);
        test.assertTrue(cableState.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WEST)
            && !cableState.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.UP),
            "data_link did not dynamically connect only to adjacent data_interface: " + cableState);

        var pipeAboveCoolant = coolantRel.above();
        var pipeFeed = pipeAboveCoolant.east();
        test.setBlock(pipeFeed, StationBlocks.PIPE.get().defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, Direction.WEST));
        test.setBlock(pipeAboveCoolant, StationBlocks.PIPE.get().defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, Direction.DOWN));
        var cornerPipeState = test.getBlockState(pipeAboveCoolant);
        test.assertTrue(cornerPipeState.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.EAST)
            && !cornerPipeState.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.NORTH),
            "fluid_pipe elbow did not dynamically connect to feeder pipe: " + cornerPipeState);

        // Verify Creative Portable Terminal grants instant out-of-the-box full-spec access in Survival Tier 3
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(test.getLevel());
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        player.getInventory().clearContent();
        var server = test.getLevel().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "aibot survival tier 3");
        try {
            test.assertTrue(!SurvivalAccess.denial(player).isEmpty() && SurvivalAccess.strict(player), "Tier 3 without terminal must block");
            player.getInventory().setItem(0, new net.minecraft.world.item.ItemStack(StationBlocks.CREATIVE_REMOTE.get()));
            test.assertTrue(SurvivalAccess.hasCreativeTerminal(player), "Creative terminal not detected in inventory");
            test.assertTrue(SurvivalAccess.denial(player).isEmpty() && !SurvivalAccess.strict(player),
                "Creative portable terminal did not unlock full-spec access");
        } finally {
            player.getInventory().clearContent();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "aibot survival tier 1");
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void flexibleShellPortsTieredCountsAndRateLimits(GameTestHelper test) {
        var level = test.getLevel();
        var front = Direction.NORTH;
        var pos = test.absolutePos(new BlockPos(3, 20, 2));
        try {
            // 1) Relocate all 3 ports away from default positions onto arbitrary shell/glass/column slots
            StationEntity.placeStructure(level, pos, front, 1, false);
            var rack = (StationEntity) level.getBlockEntity(pos);
            level.setBlockAndUpdate(StationEntity.powerPos(pos, front), StationBlocks.CASING.get().defaultBlockState());
            level.setBlockAndUpdate(StationEntity.coolantPos(pos, front), StationBlocks.CASING.get().defaultBlockState());
            level.setBlockAndUpdate(rack.portsOfType(1, StationBlocks.EXCHANGE.get()).getFirst().getBlockPos(), StationBlocks.GLASS.get().defaultBlockState());
            test.assertTrue(rack.grade() == 0, "Rack without ports must not form");

            var customPowerPos = StationEntity.offset(pos, front, -2, 0, 2);
            var customCoolPos  = StationEntity.offset(pos, front, 0, 2, 1);
            var customExchPos  = StationEntity.offset(pos, front, 0, 1, 3);
            level.setBlockAndUpdate(customPowerPos, StationBlocks.POWER.get().defaultBlockState());
            level.setBlockAndUpdate(customCoolPos, StationBlocks.COOLANT.get().defaultBlockState());
            level.setBlockAndUpdate(customExchPos, StationBlocks.EXCHANGE.get().defaultBlockState());
            test.assertTrue(rack.grade() == 1, "Relocated ports on arbitrary shell slots failed Grade 1 formation");

            // 2) Verify per-port external rate limits (Power: 1600 FE/s, Coolant: 250 mB/op & 1000 mB/s, Exchange: 16/op & 64/s)
            var energyCap = level.getCapability(Capabilities.EnergyStorage.BLOCK, customPowerPos, Direction.UP);
            test.assertTrue(energyCap != null && energyCap.receiveEnergy(5000, false) == 1600 && energyCap.receiveEnergy(100, false) == 0,
                "Power port did not enforce 1600 FE/s per-port input limit");

            var fluidCap = level.getCapability(Capabilities.FluidHandler.BLOCK, customCoolPos, Direction.UP);
            test.assertTrue(fluidCap != null && fluidCap.fill(new FluidStack(Fluids.WATER, 1000), FluidAction.EXECUTE) == 250,
                "Coolant port did not clamp single transfer to 250 mB");
            for (int i = 0; i < 3; i++) {
                test.assertTrue(fluidCap.fill(new FluidStack(Fluids.WATER, 250), FluidAction.EXECUTE) == 250, "Expected 250 mB within 1000 mB/s window");
            }
            test.assertTrue(fluidCap.fill(new FluidStack(Fluids.WATER, 250), FluidAction.EXECUTE) == 0,
                "Coolant port exceeded 1000 mB/s per-port intake limit");

            var itemCap = level.getCapability(Capabilities.ItemHandler.BLOCK, customExchPos, Direction.UP);
            var cobble64 = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 64);
            var rem1 = itemCap.insertItem(0, cobble64, false);
            test.assertTrue(rem1.getCount() == 48, "Exchange port did not clamp single insert to 16 items");
            for (int slot = 1; slot <= 3; slot++) {
                test.assertTrue(itemCap.insertItem(slot, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 16), false).isEmpty(),
                    "Expected 16-item insert within 64 items/s window");
            }
            test.assertTrue(itemCap.insertItem(4, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 16), false).getCount() == 16,
                "Exchange port exceeded 64 items/s per-port limit");

            // Verify pooled draw works from custom relocated port positions
            test.assertTrue(rack.consumeLoad(100).isEmpty(), "Relocated ports failed to supply Grade 1 load");

            // 3) Verify Grade 2 & Grade 3 distinct port count requirements
            StationEntity.placeStructure(level, pos, front, 2, false);
            test.assertTrue(rack.grade() == 2, "Default Grade 2 blueprint did not meet Grade 2 port rule");
            // Removing one Grade 2 power port drops effective grade back to 1
            level.setBlockAndUpdate(StationEntity.offset(pos, front, 2, 0, 3), StationBlocks.CASING.get().defaultBlockState());
            test.assertTrue(rack.grade() == 1, "Grade 2 with only 1 power port should downgrade to Grade 1");
            // Placing the 2nd power port on a rear glass slot restores Grade 2!
            level.setBlockAndUpdate(StationEntity.offset(pos, front, 1, 1, 4), StationBlocks.POWER.get().defaultBlockState());
            test.assertTrue(rack.grade() == 2, "Grade 2 did not accept 2nd power port on rear glass slot");

            StationEntity.placeStructure(level, pos, front, 3, false);
            test.assertTrue(rack.grade() == 3 && rack.countPorts(3).power() >= 4 && rack.countPorts(3).coolant() >= 4 && rack.countPorts(3).exchange() >= 3,
                "Grade 3 did not form with 4 power, 4 coolant, 3 exchange ports");
        } finally {
            for (var part : StationEntity.blueprintForGrade(front, 3)) {
                level.removeBlock(StationEntity.offset(pos, front, part.side(), part.up(), part.depth()), false);
            }
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void standaloneExecutionUnitWiredAndWirelessLink(GameTestHelper test) {
        var level = test.getLevel();
        var front = Direction.NORTH;
        var srvPos = test.absolutePos(new BlockPos(2, 22, 2));
        var execPos = srvPos.above(8);
        try {
            StationEntity.placeStructure(level, srvPos, front, 1, false);
            ((StationEntity) level.getBlockEntity(StationEntity.powerPos(srvPos, front))).insert(8000);
            ((StationEntity) level.getBlockEntity(StationEntity.coolantPos(srvPos, front))).changeFluid(false, 2 * StationEntity.BUCKET);
            var srv = (StationEntity) level.getBlockEntity(srvPos);

            StationEntity.placeExecutionUnit(level, execPos, front, false);
            ((StationEntity) level.getBlockEntity(StationEntity.executorPowerPos(execPos, front))).insert(8000);
            var exec = (StationEntity) level.getBlockEntity(execPos);
            test.assertTrue(exec.executorGrade() == 1 && srv.linkedExecutors().isEmpty(), "Unlinked Execution Unit should not auto-connect without wire or wireless");

            // 1) Connect via data_interface on shell slots + vertical data_link cables
            level.setBlockAndUpdate(StationEntity.offset(srvPos, front, 2, 1, 1), StationBlocks.INTERFACE.get().defaultBlockState());
            level.setBlockAndUpdate(StationEntity.offset(execPos, front, 2, 1, 1), StationBlocks.INTERFACE.get().defaultBlockState());
            for (int dy = 1; dy <= 9; dy++) {
                level.setBlockAndUpdate(StationEntity.offset(srvPos, front, 3, dy, 1), StationBlocks.DATA_PIPE.get().defaultBlockState());
            }
            exec.executorDroneBays().getFirst().setItem(0, new net.minecraft.world.item.ItemStack(StationBlocks.DRONE.get(), 12));
            test.assertTrue(srv.linkedExecutors().contains(exec) && srv.droneCount(1) == 12,
                "Wired Execution Unit did not link drones to server");

            // 2) Remove data_link cable -> link drops; install wireless_controller on both -> wireless link engages!
            level.removeBlock(StationEntity.offset(srvPos, front, 3, 5, 1), false);
            test.assertTrue(srv.linkedExecutors().isEmpty(), "Severed data_link still linked Execution Unit");
            level.setBlockAndUpdate(StationEntity.wirelessPos(srvPos, front), StationBlocks.WIRELESS.get().defaultBlockState());
            level.setBlockAndUpdate(StationEntity.executorWirelessPos(execPos, front), StationBlocks.WIRELESS.get().defaultBlockState());
            test.assertTrue(srv.linkedExecutors().contains(exec), "Wireless controllers did not link Server and Execution Unit");
        } finally {
            for (var p : StationEntity.blueprint(front)) level.removeBlock(StationEntity.offset(srvPos, front, p.side(), p.up(), p.depth()), false);
            for (var p : StationEntity.executorBlueprint(front)) level.removeBlock(StationEntity.offset(execPos, front, p.side(), p.up(), p.depth()), false);
            level.removeBlock(StationEntity.wirelessPos(srvPos, front), false);
            level.removeBlock(StationEntity.executorWirelessPos(execPos, front), false);
            for (int dy = 1; dy <= 9; dy++) level.removeBlock(StationEntity.offset(srvPos, front, 3, dy, 1), false);
        }
        test.succeed();
    }
}

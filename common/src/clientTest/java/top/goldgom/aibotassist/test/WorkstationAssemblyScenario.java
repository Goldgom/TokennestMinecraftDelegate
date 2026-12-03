package top.goldgom.aibotassist.test;

import top.goldgom.aibotassist.*;

import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;

public final class WorkstationAssemblyScenario {
    public static void run(GameTestHelper test) {
        var level = test.getLevel();
        var origin = test.absolutePos(new BlockPos(1, 18, 1));
        var player = new net.minecraft.server.level.ServerPlayer(
            level.getServer(), level,
            new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "assembly-tester"),
            net.minecraft.server.level.ClientInformation.createDefault()
        );
        var args = new JsonObject();
        args.addProperty("kind", "ai_workstation");
        for (var field : List.of("x", "y", "z")) args.addProperty(field, 0);
        for (var front : Direction.Plane.HORIZONTAL) {
            args.addProperty("facing", front.getName());
            var description = MachineBlueprints.describe(player, args);
            var plan = Plan.parse(description.get("plan").toString());
            test.assertTrue(plan.blocks().size() == StationEntity.blueprint(front).size(), "Base rack must include every layer");
            WorkstationAssembly.preflight(level, origin, plan);
            for (var cell : plan.blocks()) level.setBlockAndUpdate(origin.offset(cell.x(), cell.y(), cell.z()), SpecialPlacement.state(cell));
            var rack = (StationEntity) level.getBlockEntity(origin);
            test.assertTrue(rack.grade() == 1 && level.getBlockState(origin).getValue(StationBlocks.FORMED),
                "Returned blueprint failed server formation or FORMED state for " + front);
            for (var cell : plan.blocks()) level.removeBlock(origin.offset(cell.x(), cell.y(), cell.z()), false);
        }

        // Verify the execution blueprint across all four horizontal facings.
        var execArgs = new JsonObject();
        execArgs.addProperty("kind", "ai_execution_unit");
        for (var field : List.of("x", "y", "z")) execArgs.addProperty(field, 0);
        for (var front : Direction.Plane.HORIZONTAL) {
            execArgs.addProperty("facing", front.getName());
            var description = MachineBlueprints.describe(player, execArgs);
            var execPlan = Plan.parse(description.get("plan").toString());
            test.assertTrue(execPlan.blocks().size() == StationEntity.executorBlueprint(front).size(), "Execution blueprint omitted hardware");
            WorkstationAssembly.preflight(level, origin, execPlan);
            for (var cell : execPlan.blocks()) level.setBlockAndUpdate(origin.offset(cell.x(), cell.y(), cell.z()), SpecialPlacement.state(cell));
            var exec = (StationEntity) level.getBlockEntity(origin);
            test.assertTrue(exec.executorGrade() == 1 && level.getBlockState(origin).getValue(StationBlocks.FORMED),
                "AI Execution Unit blueprint failed formation or FORMED state for " + front);
            for (var cell : execPlan.blocks()) level.removeBlock(origin.offset(cell.x(), cell.y(), cell.z()), false);
        }

        args.addProperty("facing", "west");
        var plan = Plan.parse(MachineBlueprints.describe(player, args).get("plan").toString());
        var missing = plan.blocks().stream().filter(cell -> cell.block().equals("aibotassist:matrix_core")).findFirst().orElseThrow();
        var bad = new Plan("missing core", plan.blocks().stream().filter(cell -> !cell.equals(missing)).toList());
        try {
            WorkstationAssembly.preflight(level, origin, bad);
            throw new AssertionError("Preflight accepted incomplete AI plan");
        } catch (IllegalArgumentException rejected) {
            test.assertTrue(rejected.getMessage().contains("matrix_core") && level.isEmptyBlock(origin), "Preflight must report missing hardware before modification");
        }
        for (var cell : bad.blocks()) level.setBlockAndUpdate(origin.offset(cell.x(), cell.y(), cell.z()), SpecialPlacement.state(cell));
        WorldTools.blueprint(player, "bad", origin, bad);
        var query = new JsonObject();
        query.addProperty("task_id", "bad");
        var checked = WorldTools.handle(player, "verify_result", query);
        test.assertTrue(checked.get("matches").getAsBoolean() && !checked.get("all_workstations_ready").getAsBoolean(),
            "A perfect copy of a broken plan was reported as operational");
        var differences = WorkstationAssembly.inspect(level, origin, 2).getAsJsonArray("differences");
        test.assertTrue(differences.size() == 1 && differences.get(0).getAsJsonObject().get("expected").getAsString().endsWith("matrix_core"), "Wrong repair target");
        StationEntity.placeStructure(level, origin, Direction.WEST, false);
        var power = (StationEntity) level.getBlockEntity(StationEntity.powerPos(origin, Direction.WEST));
        var coolant = (StationEntity) level.getBlockEntity(StationEntity.coolantPos(origin, Direction.WEST));
        power.insert(80);
        var dry = WorkstationAssembly.inspect(level, origin, 2);
        test.assertTrue(dry.get("formed").getAsBoolean() && !dry.get("ready_for_access").getAsBoolean(), "Dry rack should report formed but offline");
        coolant.changeFluid(false, 810);
        var wet = WorkstationAssembly.inspect(level, origin, 2);
        test.assertTrue(wet.get("ready_for_access").getAsBoolean() && power.stored() == 80 && coolant.fluid(false) == 810,
            "Inspection must report readiness without charging power or water");
        var formedRack = (StationEntity) level.getBlockEntity(origin);
        formedRack.markWorking(60);
        test.assertTrue(formedRack.visualWorking(), "markWorking did not engage active working VFX state");
        BlockPos coreCell = StationEntity.offset(origin, Direction.WEST, 0, 1, 1);
        test.assertTrue(level.getBlockState(coreCell).getValue(StationBlocks.FORMED), "Constituent block did not switch to FORMED=true");
        level.removeBlock(coreCell, false);
        test.assertTrue(!level.getBlockState(origin).getValue(StationBlocks.FORMED) && formedRack.visualGrade() == 0,
            "Breaking a constituent block did not immediately revert FORMED megastructure state");
        test.succeed();
    }

    private WorkstationAssemblyScenario() {}
}

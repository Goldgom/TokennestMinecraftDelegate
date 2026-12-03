package top.goldgom.aibotassist;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Server and AI Execution Unit multiblock construction, preflight, and diagnostics. */
public final class WorkstationAssembly {
    static final String TERMINAL = "aibotassist:operation_terminal";
    static final String EXECUTOR = "aibotassist:execution_unit";

    static Plan plan(Direction front, BlockPos terminal) {
        if (!front.getAxis().isHorizontal()) throw new IllegalArgumentException("终端必须水平朝向");
        List<Plan.Placement> cells = new ArrayList<>();
        for (var part : StationEntity.blueprint(front)) {
            var pos = StationEntity.offset(terminal, front, part.side(), part.up(), part.depth());
            var facing = part.block().defaultBlockState().hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? Map.of("facing", part.outward().getName()) : Map.<String, String>of();
            cells.add(new Plan.Placement(pos.getX(), pos.getY(), pos.getZ(), id(part.block()), facing, ""));
        }
        return new Plan("AI 算力服务器", cells);
    }

    static Plan executorPlan(Direction front, BlockPos controller) {
        if (!front.getAxis().isHorizontal()) throw new IllegalArgumentException("执行单元主控台必须水平朝向");
        List<Plan.Placement> cells = new ArrayList<>();
        for (var part : StationEntity.executorBlueprint(front)) {
            var pos = StationEntity.offset(controller, front, part.side(), part.up(), part.depth());
            var facing = part.block().defaultBlockState().hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? Map.of("facing", part.outward().getName()) : Map.<String, String>of();
            cells.add(new Plan.Placement(pos.getX(), pos.getY(), pos.getZ(), id(part.block()), facing, ""));
        }
        return new Plan("AI 执行单元", cells);
    }

    private static String id(Block block) { return BuiltInRegistries.BLOCK.getKey(block).toString(); }

    private static final Set<String> FLEXIBLE_SHELL_IDS = Set.of(
        "aibotassist:server_casing", "aibotassist:server_glass", "aibotassist:cooling_column",
        "aibotassist:energy_input", "aibotassist:cooling_port", "aibotassist:item_exchange", "aibotassist:data_interface"
    );

    private static final Set<String> EXEC_FLEXIBLE_SHELL_IDS = Set.of(
        "aibotassist:actuator_casing", "aibotassist:actuator_glass",
        "aibotassist:energy_input", "aibotassist:item_exchange", "aibotassist:data_interface"
    );

    private static boolean accepts(Block expected, String actual) {
        if (id(expected).equals(actual)) return true;
        return StationEntity.isFlexibleShellSlot(expected) && FLEXIBLE_SHELL_IDS.contains(actual);
    }

    private static boolean acceptsExecutor(Block expected, String actual) {
        if (id(expected).equals(actual)) return true;
        return StationEntity.isExecutorFlexibleShellSlot(expected) && EXEC_FLEXIBLE_SHELL_IDS.contains(actual);
    }

    public static void preflight(ServerLevel level, BlockPos origin, Plan plan) {
        boolean hasTerm = plan.blocks().stream().anyMatch(p -> TERMINAL.equals(p.block()));
        boolean hasExec = plan.blocks().stream().anyMatch(p -> EXECUTOR.equals(p.block()));
        if (!hasTerm && !hasExec) return;

        Map<BlockPos, String> planned = new HashMap<>();
        for (var remove : plan.removals()) planned.put(origin.offset(remove.x(), remove.y(), remove.z()), "minecraft:air");
        for (var p : plan.blocks()) planned.put(origin.offset(p.x(), p.y(), p.z()), p.block());

        if (hasTerm) {
            var rackParts = new HashSet<String>(FLEXIBLE_SHELL_IDS);
            for (var part : StationEntity.blueprint(Direction.NORTH)) rackParts.add(id(part.block()));
            for (var p : plan.blocks()) {
                if (!TERMINAL.equals(p.block())) continue;
                var pos = origin.offset(p.x(), p.y(), p.z());
                int rackCells = 0;
                for (var adjacent : BlockPos.betweenClosed(pos.offset(-3, -1, -3), pos.offset(3, 3, 3))) {
                    if (rackParts.contains(planned.get(adjacent)) && ++rackCells >= 24) break;
                }
                if (rackCells < 24) continue;
                var front = Direction.byName(p.properties().getOrDefault("facing", "north"));
                if (front == null || !front.getAxis().isHorizontal()) throw new IllegalArgumentException("终端必须水平朝向");
                int pow = 0, cool = 0, exch = 0, iface = 0;
                for (var part : StationEntity.blueprint(front)) {
                    var cell = StationEntity.offset(pos, front, part.side(), part.up(), part.depth());
                    String actual = planned.get(cell);
                    if (actual == null) actual = level.hasChunkAt(cell) ? id(level.getBlockState(cell).getBlock()) : "unloaded";
                    if (!accepts(part.block(), actual)) throw new IllegalArgumentException("机柜预检未通过，终端 " + pos.toShortString()
                        + "，" + cell.toShortString() + " 需要 " + id(part.block()) + "，方案为 " + actual + "。请用 machine_blueprint(kind=ai_workstation)。");
                    if (StationEntity.isFlexibleShellSlot(part.block())) {
                        switch (actual) {
                            case "aibotassist:energy_input" -> pow++;
                            case "aibotassist:cooling_port" -> cool++;
                            case "aibotassist:item_exchange" -> exch++;
                            case "aibotassist:data_interface" -> iface++;
                        }
                    }
                }
                var counts = new StationEntity.PortCounts(pow, cool, exch, iface);
                var rule = WorkstationRules.portRule(1);
                if (!counts.meets(rule)) {
                    throw new IllegalArgumentException("机柜端口配额不满足要求：Ⅰ级至少需要 energy_input×" + rule.minPower()
                        + "、cooling_port×" + rule.minCoolant() + "、item_exchange×" + rule.minExchange()
                        + "（总端口不超过 " + rule.maxTotalPorts() + " 个）");
                }
            }
        }

        if (hasExec) {
            var execParts = new HashSet<String>(EXEC_FLEXIBLE_SHELL_IDS);
            for (var part : StationEntity.executorBlueprint(Direction.NORTH)) execParts.add(id(part.block()));
            for (var p : plan.blocks()) {
                if (!EXECUTOR.equals(p.block())) continue;
                var pos = origin.offset(p.x(), p.y(), p.z());
                int execCells = 0;
                for (var adjacent : BlockPos.betweenClosed(pos.offset(-3, -1, -3), pos.offset(3, 3, 3))) {
                    if (execParts.contains(planned.get(adjacent)) && ++execCells >= 24) break;
                }
                if (execCells < 24) continue;
                var front = Direction.byName(p.properties().getOrDefault("facing", "north"));
                if (front == null || !front.getAxis().isHorizontal()) throw new IllegalArgumentException("执行单元主控台必须水平朝向");
                int pow = 0, exch = 0, iface = 0;
                for (var part : StationEntity.executorBlueprint(front)) {
                    var cell = StationEntity.offset(pos, front, part.side(), part.up(), part.depth());
                    String actual = planned.get(cell);
                    if (actual == null) actual = level.hasChunkAt(cell) ? id(level.getBlockState(cell).getBlock()) : "unloaded";
                    if (!acceptsExecutor(part.block(), actual)) throw new IllegalArgumentException("AI 执行单元预检未通过，主控台 " + pos.toShortString()
                        + "，" + cell.toShortString() + " 需要 " + id(part.block()) + "，方案为 " + actual + "。请用 machine_blueprint(kind=ai_execution_unit)。");
                    if (StationEntity.isExecutorFlexibleShellSlot(part.block())) {
                        switch (actual) {
                            case "aibotassist:energy_input" -> pow++;
                            case "aibotassist:item_exchange" -> exch++;
                            case "aibotassist:data_interface" -> iface++;
                        }
                    }
                }
                var counts = new StationEntity.PortCounts(pow, 0, exch, iface);
                var rule = WorkstationRules.EXEC_PORT_RULE;
                if (!counts.meets(rule)) {
                    throw new IllegalArgumentException("AI 执行单元端口配额不满足要求：至少需要 energy_input×" + rule.minPower()
                        + "、item_exchange×" + rule.minExchange() + "（总端口不超过 " + rule.maxTotalPorts() + " 个）");
                }
            }
        }
    }

    public static JsonObject inspect(ServerLevel level, BlockPos terminal, int tier) {
        var report = new JsonObject();
        report.addProperty("terminal", terminal.toShortString());
        if (!level.hasChunkAt(terminal) || !level.getBlockState(terminal).is(StationBlocks.TERMINAL.get())
                || !(level.getBlockEntity(terminal) instanceof StationEntity rack)) {
            report.addProperty("formed", false);
            report.addProperty("ready_for_access", false);
            report.addProperty("reason", "操作终端不存在或区块未加载");
            return report;
        }
        Direction front = StationEntity.frontOf(rack.getBlockState());
        var diffs = new JsonArray();
        int count = 0;
        for (var part : StationEntity.blueprint(front)) {
            var pos = StationEntity.offset(terminal, front, part.side(), part.up(), part.depth());
            String actual = level.hasChunkAt(pos) ? id(level.getBlockState(pos).getBlock()) : "unloaded";
            if (accepts(part.block(), actual)) continue;
            count++;
            var diff = new JsonObject();
            diff.addProperty("position", pos.toShortString());
            diff.addProperty("expected", id(part.block()));
            diff.addProperty("actual", actual);
            diffs.add(diff);
        }
        report.addProperty("facing", front.getName());
        int grade = rack.grade();
        int scanGrade = Math.max(1, grade);
        var portCounts = rack.countPorts(scanGrade);
        report.addProperty("formed", grade > 0);
        report.addProperty("grade", grade);
        report.addProperty("power_ports", portCounts.power());
        report.addProperty("coolant_ports", portCounts.coolant());
        report.addProperty("exchange_ports", portCounts.exchange());
        report.addProperty("interface_ports", portCounts.dataInterface());
        report.addProperty("linked_executors", rack.linkedExecutors().size());
        report.addProperty("mismatched", count);
        report.add("differences", diffs);
        var powerPorts = rack.portsOfType(scanGrade, StationBlocks.POWER.get());
        var coolantPorts = rack.portsOfType(scanGrade, StationBlocks.COOLANT.get());
        var powerPos = powerPorts.isEmpty() ? StationEntity.powerPos(terminal, front) : powerPorts.getFirst().getBlockPos();
        var coldPos = coolantPorts.isEmpty() ? StationEntity.coolantPos(terminal, front) : coolantPorts.getFirst().getBlockPos();
        report.addProperty("power_input", powerPos.toShortString());
        report.addProperty("coolant_port", coldPos.toShortString());
        int sumFe = powerPorts.stream().mapToInt(StationEntity::stored).sum();
        double sumColdMb = coolantPorts.stream().mapToDouble(ce -> ce.fluid(false) / 81.0).sum();
        double sumHotMb = coolantPorts.stream().mapToDouble(ce -> ce.fluid(true) / 81.0).sum();
        report.addProperty("stored_fe", sumFe);
        report.addProperty("cold_mb", sumColdMb);
        report.addProperty("hot_mb", sumHotMb);
        String reason = count == 0 ? rack.supply(Math.max(2, tier), false) : "机柜未成形，请先修复 differences 中的方块";
        report.addProperty("ready_for_access", reason.isEmpty());
        report.addProperty("reason", reason);
        return report;
    }

    public static JsonObject inspectExecutor(ServerLevel level, BlockPos controller) {
        var report = new JsonObject();
        report.addProperty("controller", controller.toShortString());
        if (!level.hasChunkAt(controller) || !level.getBlockState(controller).is(StationBlocks.EXECUTION_UNIT.get())
                || !(level.getBlockEntity(controller) instanceof StationEntity exec)) {
            report.addProperty("formed", false);
            report.addProperty("ready", false);
            report.addProperty("reason", "AI 执行单元主控台不存在或区块未加载");
            return report;
        }
        Direction front = StationEntity.frontOf(exec.getBlockState());
        var diffs = new JsonArray();
        int count = 0;
        for (var part : StationEntity.executorBlueprint(front)) {
            var pos = StationEntity.offset(controller, front, part.side(), part.up(), part.depth());
            String actual = level.hasChunkAt(pos) ? id(level.getBlockState(pos).getBlock()) : "unloaded";
            if (acceptsExecutor(part.block(), actual)) continue;
            count++;
            var diff = new JsonObject();
            diff.addProperty("position", pos.toShortString());
            diff.addProperty("expected", id(part.block()));
            diff.addProperty("actual", actual);
            diffs.add(diff);
        }
        int grade = exec.executorGrade();
        var portCounts = exec.executorCountPorts();
        var powerPorts = exec.executorPortsOfType(StationBlocks.POWER.get());
        int sumFe = powerPorts.stream().mapToInt(StationEntity::stored).sum();
        var linkedServers = StationGrid.get(level).linkedServersForExecutor(level, exec);
        report.addProperty("facing", front.getName());
        report.addProperty("formed", grade > 0);
        report.addProperty("power_ports", portCounts.power());
        report.addProperty("exchange_ports", portCounts.exchange());
        report.addProperty("interface_ports", portCounts.dataInterface());
        report.addProperty("wireless", exec.wireless());
        report.addProperty("stored_fe", sumFe);
        report.addProperty("drones", exec.executorDroneCount());
        report.addProperty("crafting_grid", exec.hasCraftingModule() ? 3 : 2);
        report.addProperty("linked_servers", linkedServers.size());
        report.addProperty("mismatched", count);
        report.add("differences", diffs);
        String reason = count == 0 ? exec.executorSupply(false) : "AI 执行单元未成形，请先修复 differences 中的方块";
        report.addProperty("ready", reason.isEmpty());
        report.addProperty("reason", reason);
        return report;
    }

    private WorkstationAssembly() {}
}

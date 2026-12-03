package top.goldgom.aibotassist;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;

/** Read-only repair steps derived from the physical server and its current workload. */
final class StationRepair {
    static JsonArray inspect(StationEntity station, int tier, String model, int available, int demand, StationEntity master) {
        var issues = new JsonArray();
        var level = (ServerLevel) station.getLevel();
        var terminal = station.getBlockPos();
        var front = StationEntity.frontOf(station.getBlockState());
        int grade = station.grade();
        if (grade == 0) {
            var layers = new LinkedHashMap<Integer, JsonArray>();
            var needsRepair = new HashSet<Integer>();
            for (var part : StationEntity.blueprint(front)) {
                var pos = StationEntity.offset(terminal, front, part.side(), part.up(), part.depth());
                var actual = level.hasChunkAt(pos) ? level.getBlockState(pos).getBlock() : null;
                boolean flexible = StationEntity.isFlexibleShellSlot(part.block());
                boolean matches = actual == part.block() || (flexible && actual != null && StationEntity.isFlexibleShellSlot(actual));
                var cell = new JsonObject();
                cell.addProperty("side", part.side());
                cell.addProperty("depth", part.depth());
                cell.addProperty("pos", pos.toShortString());
                cell.addProperty("expected", BuiltInRegistries.BLOCK.getKey(part.block()).toString());
                cell.addProperty("actual", actual == null ? "" : BuiltInRegistries.BLOCK.getKey(actual).toString());
                cell.addProperty("matches", matches);
                cell.addProperty("flexible", flexible);
                layers.computeIfAbsent(part.up(), layer -> new JsonArray()).add(cell);
                if (!matches) needsRepair.add(part.up());
            }
            for (var layer : layers.entrySet()) {
                if (!needsRepair.contains(layer.getKey())) continue;
                var issue = issue(issues, "structure");
                issue.addProperty("layer", layer.getKey() + 1);
                issue.addProperty("front", front.getName());
                issue.add("cells", layer.getValue());
            }
            if (needsRepair.isEmpty()) {
                var counts = station.countPorts(1);
                var rule = WorkstationRules.portRule(1);
                var issue = issue(issues, "ports");
                issue.addProperty("power", Math.max(0, rule.minPower() - counts.power()));
                issue.addProperty("cold", Math.max(0, rule.minCoolant() - counts.coolant()));
                issue.addProperty("exchange", Math.max(0, rule.minExchange() - counts.exchange()));
                issue.addProperty("extra", Math.max(0, counts.total() - rule.maxTotalPorts()));
            }
        }

        if (grade > 0) {
            int resourceGrade = tier >= 3 ? grade : 1;
            addPowerIssues(issues, station, resourceGrade, tier >= 3 ? 1 : demand);
            if (tier >= 3 && master != station) {
                int masterGrade = master.grade();
                if (masterGrade > 0) addPowerIssues(issues, master, masterGrade, 1);
            }
        }
        if (tier >= 3 && grade > 0 && !model.isBlank() && issues.isEmpty() && demand > available) {
            var issue = issue(issues, "capacity");
            issue.addProperty("required", demand);
            issue.addProperty("available", available);
        }
        return issues;
    }

    private static JsonObject issue(JsonArray issues, String kind) {
        var issue = new JsonObject();
        issue.addProperty("kind", kind);
        issues.add(issue);
        return issue;
    }

    private static void addPowerIssues(JsonArray issues, StationEntity station, int grade, int demand) {
        var shortages = new ArrayList<StationEntity.PowerShortage>();
        station.power(grade, demand, false, shortages);
        for (var shortage : shortages) {
            var issue = issue(issues, shortage.kind());
            issue.addProperty("amount", shortage.amount());
            issue.addProperty("station", station.getBlockPos().toShortString());
            var ports = station.portsOfType(grade, shortage.kind().equals("power") ? StationBlocks.POWER.get() : StationBlocks.COOLANT.get());
            var coords = new JsonArray();
            for (var port : ports) coords.add(port.getBlockPos().toShortString());
            issue.add("positions", coords);
        }
    }

    private StationRepair() {}
}

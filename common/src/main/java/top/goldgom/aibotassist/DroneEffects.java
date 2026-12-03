package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import dev.architectury.networking.NetworkManager;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** All users of a launch node share its hangar until the last visual drone has returned. */
public final class DroneEffects {
    static final int BUILT_IN_DRONES = 6;
    private DroneEffects() {}

    record Launch(Object key, StationEntity station, StationEntity executor, Vec3 position, int capacity) {}
    private record Active(Launch launch, DroneFlight flight, ServerLevel level, AABB visibility, JsonObject route, Set<ServerPlayer> viewers) {
        void show(ServerPlayer player) {
            if (!viewers.contains(player) && NetworkManager.canPlayerReceive(player, Wire.Down.TYPE)) {
                route.addProperty("sent_tick", level.getGameTime());
                NetworkManager.sendToPlayer(player, new Wire.Down(route.toString()));
                viewers.add(player);
            }
        }
    }
    private static final Map<UUID, Active> active = new LinkedHashMap<>();

    static Launch launch(ServerPlayer player, BlockPos target) {
        int limit = SurvivalAccess.settings(player.server).droneLimit;
        int builtIn = Math.min(BUILT_IN_DRONES, limit);
        var rack = SurvivalAccess.isPortableSelected(player) ? null : SurvivalAccess.active(player);
        boolean strict = SurvivalAccess.strict(player);
        if (rack == null) {
            if (strict) throw new IllegalArgumentException("执行单元已断开");
            return new Launch(player.getUUID(), null, null, player.position().add(0, player.getBbHeight() * 0.72, 0), builtIn);
        }
        Launch best = null;
        boolean bestFree = false;
        double bestDistance = Double.MAX_VALUE;
        for (var exec : rack.linkedExecutors()) {
            int capacity = Math.min(limit, exec.executorDroneCount());
            if (capacity == 0 && !strict) capacity = builtIn;
            if (capacity == 0) continue;
            var key = GlobalPos.of(player.level().dimension(), exec.getBlockPos());
            var candidate = new Launch(key, rack, exec, exec.executorDroneLaunchPos().getCenter(), capacity);
            boolean free = available(candidate) > 0;
            double distance = exec.getBlockPos().distSqr(target);
            if (best == null || free && !bestFree || free == bestFree && distance < bestDistance) {
                best = candidate;
                bestFree = free;
                bestDistance = distance;
            }
        }
        if (best != null) return best;
        if (strict) throw new IllegalArgumentException("请连接在线执行单元并在机库装入工程蜂群无人机");
        var home = rack.getBlockPos().relative(StationEntity.frontOf(rack.getBlockState())).getCenter().add(0, 0.6, 0);
        return new Launch(GlobalPos.of(player.level().dimension(), rack.getBlockPos()), rack, null, home, builtIn);
    }

    static int available(Launch launch) {
        int occupied = 0;
        for (var entry : active.values()) {
            if (entry.launch.key.equals(launch.key)) occupied += entry.flight.drones();
        }
        return Math.max(0, launch.capacity - occupied);
    }

    static boolean connected(ServerPlayer player, Launch launch) {
        boolean portable = SurvivalAccess.isPortableSelected(player);
        if (launch.station == null) return portable || SurvivalAccess.active(player) == null;
        if (portable || SurvivalAccess.active(player) != launch.station) return false;
        return launch.executor == null || launch.station.linkedExecutors().contains(launch.executor)
            && (!SurvivalAccess.strict(player) || launch.executor.executorDroneCount() > 0);
    }

    public static int flightTicks(double distanceBlocks, boolean strict, int drones) {
        double speed = strict ? 0.72 + Math.min(0.48, Math.max(0, drones - 1) * 0.015) : 1.45;
        return Math.clamp((int)Math.ceil(Math.max(0, distanceBlocks) / speed), 6, strict ? 160 : 80);
    }

    static void dispatch(ServerPlayer owner, Launch launch, DroneFlight flight, boolean consumePower) {
        if (available(launch) < flight.drones()) throw new IllegalStateException("无人机正在返航");
        var level = owner.serverLevel();
        int duration = (int)(flight.end() - level.getGameTime());
        if (launch.executor != null) {
            if (consumePower) {
                String error = launch.executor.executorSupply(true);
                if (!error.isEmpty()) throw new IllegalArgumentException(error);
            }
            launch.executor.markWorking(duration);
        }
        if (launch.station != null) launch.station.markWorking(duration);
        AABB bounds = new AABB(flight.home(), flight.home());
        for (var wave : flight.waves()) {
            for (var pos : wave.sites()) bounds = bounds.minmax(new AABB(pos));
        }
        var route = flight.packet(level.dimension().location().toString());
        var entry = new Active(launch, flight, level, bounds.inflate(128), route, new HashSet<>());
        active.put(flight.id(), entry);
        for (var viewer : level.players()) {
            if (viewer == owner || entry.visibility.contains(viewer.position())) entry.show(viewer);
        }
    }

    static void cancel(DroneFlight flight) {
        if (flight == null) return;
        var entry = active.remove(flight.id());
        if (entry == null) return;
        var msg = new JsonObject();
        msg.addProperty("action", "drone_cancel");
        msg.addProperty("id", flight.id().toString());
        var packet = new Wire.Down(msg.toString());
        for (var viewer : entry.viewers) {
            if (viewer.serverLevel() == entry.level && !viewer.hasDisconnected()) NetworkManager.sendToPlayer(viewer, packet);
        }
    }

    static void tick() {
        var it = active.values().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            long now = entry.level.getGameTime();
            if (now >= entry.flight.end()) {
                it.remove();
                continue;
            }
            entry.viewers.removeIf(viewer -> viewer.serverLevel() != entry.level || viewer.hasDisconnected());
            if (now % 10 == 0) {
                for (var viewer : entry.level.players()) {
                    if (entry.visibility.contains(viewer.position())) entry.show(viewer);
                }
            }
        }
    }

    static void clear() { active.clear(); }

    public static void dispatchSingle(ServerPlayer player, BlockPos target) {
        if (target == null) return;
        Launch origin;
        try { origin = launch(player, target); }
        catch (IllegalArgumentException missing) { return; }
        if (available(origin) == 0) return;
        var flight = DroneFlight.plan(origin.position, player.serverLevel().getGameTime(),
            List.of(List.of(target)), List.of(10), SurvivalAccess.strict(player));
        dispatch(player, origin, flight, false);
    }
}

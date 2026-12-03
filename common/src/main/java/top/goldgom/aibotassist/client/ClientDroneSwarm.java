package top.goldgom.aibotassist.client;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import top.goldgom.aibotassist.DroneFlight;
import top.goldgom.aibotassist.StationBlocks;

/** The server's flight clock drives the drones and the work beams, even if a launch was out of view. */
public final class ClientDroneSwarm {
    private record Swarm(ClientLevel level, DroneFlight flight, long localStart, Display.ItemDisplay[] displays) {
        void discard(int lane) {
            var display = displays[lane];
            if (display != null && level.getEntity(display.getId()) == display)
                level.removeEntity(display.getId(), Entity.RemovalReason.DISCARDED);
            displays[lane] = null;
        }

        void render(long age) {
            for (int lane = 0; lane < displays.length; lane++) {
                var pose = flight.pose(lane, age);
                var pos = pose.position();
                if (!level.hasChunkAt(BlockPos.containing(pos))) {
                    discard(lane);
                    continue;
                }
                var display = displays[lane];
                if (display == null || level.getEntity(display.getId()) != display) {
                    display = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, level);
                    display.setId(nextClientId--);
                    display.noPhysics = true;
                    display.setNoGravity(true);
                    display.moveTo(pos.x, pos.y, pos.z, 0, 0);
                    display.getSlot(0).set(new ItemStack(StationBlocks.DRONE.get()));
                    level.addEntity(display);
                    displays[lane] = display;
                }
                var delta = pos.subtract(display.position());
                display.setOldPosAndRot();
                display.setPos(pos);
                if (delta.horizontalDistanceSqr() > 0.0001)
                    display.setYRot((float)Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90);
                display.setXRot((float)Math.clamp(-delta.y * 28, -20, 20));
                if (age % 2 == 0) level.addParticle(ParticleTypes.END_ROD, pos.x, pos.y+0.08, pos.z, 0, -0.01, 0);
                if (pose.beam() != null) {
                    for (int step = 1; step <= 3; step++) {
                        var spark = pos.lerp(pose.beam(), step / 3.0);
                        level.addParticle(ParticleTypes.ELECTRIC_SPARK, spark.x, spark.y, spark.z, 0, -0.02, 0);
                    }
                }
            }
        }

        void clear() {
            for (int lane = 0; lane < displays.length; lane++) discard(lane);
        }
    }

    private static int nextClientId = -210_000;
    private static final Map<UUID, Swarm> active = new HashMap<>();
    private ClientDroneSwarm() {}

    public static void spawn(JsonObject packet) {
        var level = Minecraft.getInstance().level;
        if (level == null || !packet.has("waves") || !level.dimension().location().toString().equals(packet.get("dimension").getAsString())) return;
        var flight = DroneFlight.read(packet);
        if (active.containsKey(flight.id())) return;
        // Vanilla syncs the client clock periodically. Anchor the first frame to dispatch time so
        // normal clock skew cannot skip takeoff, and late observers join the current leg.
        long sent = packet.get("sent_tick").getAsLong();
        if (sent >= flight.end()) return;
        long localStart = level.getGameTime() + flight.start() - sent;
        var swarm = new Swarm(level, flight, localStart, new Display.ItemDisplay[flight.drones()]);
        active.put(flight.id(), swarm);
        swarm.render(Math.max(0, level.getGameTime()-localStart));
    }

    public static void cancel(UUID id) {
        var swarm = active.remove(id);
        if (swarm != null) swarm.clear();
    }

    public static int activeCount() {
        return active.values().stream().mapToInt(swarm -> swarm.flight.drones()).sum();
    }

    public static void tick(Minecraft mc) {
        var it = active.values().iterator();
        while (it.hasNext()) {
            var swarm = it.next();
            long age = swarm.level.getGameTime() - swarm.localStart;
            if (mc.level != swarm.level || age >= swarm.flight.end() - swarm.flight.start()) {
                swarm.clear();
                it.remove();
            } else if (!mc.isPaused()) {
                swarm.render(Math.max(0, age));
            }
        }
    }

    public static void clear() {
        active.values().forEach(Swarm::clear);
        active.clear();
    }
}

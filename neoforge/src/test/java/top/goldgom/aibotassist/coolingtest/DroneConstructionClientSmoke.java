package top.goldgom.aibotassist.coolingtest;

import com.google.gson.*;
import dev.architectury.networking.NetworkManager;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Display;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.*;
import top.goldgom.aibotassist.client.ClientDroneSwarm;
import top.goldgom.aibotassist.client.ClientMod;

/** Exercise the normal observe/execute packets and inspect actual client entities and block updates. */
@EventBusSubscriber(modid="aibotassist_cooling_test", value=Dist.CLIENT)
public final class DroneConstructionClientSmoke {
    private static final BlockPos STAND = new BlockPos(32,160,32), RACK = STAND.east(3), UNIT = RACK.east(8);
    private static final BlockPos FIRST = STAND.north(22), SECOND = STAND.west(18);
    private static CompletableFuture<JsonObject> reply;
    private static int step, run, ticks, landed;
    private static boolean sawLaunch, sawFirst, sawSecond;
    private static Vec3 home;
    private static String token;
    private static double launchDistance;
    private static boolean loggedLaunch;

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("aibotassist.droneSmoke")) return;
        var mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        var server = mc.getSingleplayerServer();
        if (mc.level == null || mc.player == null || server == null || mc.getOverlay() != null) return;
        if (mc.screen != null) mc.setScreen(null);
        if (++ticks > 600) throw new AssertionError("Timed out in drone smoke run " + run + ", step " + step + ", landed " + landed);
        switch (step) {
            case 0 -> {
                home = server.submit(() -> setup(server.getPlayerList().getPlayers().getFirst())).join();
                sawLaunch = sawFirst = sawSecond = false;
                loggedLaunch = false;
                launchDistance = Double.MAX_VALUE;
                landed = 0;
            }
            case 1 -> {
                if (!mc.level.hasChunkAt(FIRST) || !mc.level.hasChunkAt(SECOND) || !mc.player.blockPosition().equals(STAND)
                    || !mc.level.getBlockState(FIRST).isAir() || !mc.level.getBlockState(SECOND).isAir()) return;
                var msg = new JsonObject();
                msg.addProperty("action","agent_observe");
                reply = send(msg);
            }
            case 2 -> {
                if (!reply.isDone()) return;
                var observed = reply.join();
                if (!observed.has("token")) throw new AssertionError(observed);
                token = observed.get("token").getAsString();
                var msg = new JsonObject();
                msg.addProperty("action","agent_execute");
                msg.addProperty("id",token);
                var plan = new JsonObject();
                var blocks = new JsonArray();
                for (var target : List.of(FIRST, SECOND)) {
                    var b = new JsonObject();
                    b.addProperty("x",target.getX()-STAND.getX());
                    b.addProperty("y",0); b.addProperty("z",target.getZ()-STAND.getZ());
                    b.addProperty("block", target.equals(FIRST) ? "minecraft:cobblestone" : "minecraft:oak_door");
                    blocks.add(b);
                }
                plan.addProperty("reply",""); plan.add("blocks",blocks);
                msg.addProperty("plan",plan.toString());
                reply = send(msg);
            }
            case 3 -> {
                if (reply.isDone() && !"running".equals(reply.join().get("status").getAsString()))
                    throw new AssertionError("Build not queued: " + reply.join());
                if (ClientDroneSwarm.activeCount() > 1) throw new AssertionError("Exceeded launch or hangar limit");
                if (!loggedLaunch && ClientDroneSwarm.activeCount() > 0) {
                    var registry = ClientDroneSwarm.class.getDeclaredField("active");
                    registry.setAccessible(true);
                    var swarm = ((Map<?,?>) registry.get(null)).values().iterator().next();
                    var route = swarm.getClass().getDeclaredField("flight");
                    route.setAccessible(true);
                    var flight = (DroneFlight)route.get(swarm);
                    System.out.println("Drone fixture run=" + run + ", expected=" + home + ", actual=" + flight.home()
                        + ", clientAge=" + (mc.level.getGameTime()-flight.start()) + ", player=" + mc.player.position());
                    if (flight.home().distanceTo(home)>2) throw new AssertionError("Wrong launch node: " + flight.home() + " vs " + home);
                    loggedLaunch = true;
                }
                boolean first = mc.level.getBlockState(FIRST).is(Blocks.COBBLESTONE);
                boolean second = mc.level.getBlockState(SECOND).is(Blocks.OAK_DOOR);
                for (var ent : mc.level.entitiesForRendering()) {
                    if (!(ent instanceof Display.ItemDisplay display) || !display.getSlot(0).get().is(StationBlocks.DRONE.get())) continue;
                    var pos = display.position();
                    launchDistance = Math.min(launchDistance, pos.distanceTo(home));
                    if (pos.distanceTo(home) < 3 && !sawLaunch) {
                        if (first || second) throw new AssertionError("Block appeared at launch");
                        sawLaunch = true;
                        server.execute(() -> DroneEffects.dispatchSingle(server.getPlayerList().getPlayers().getFirst(), FIRST));
                    }
                    if (pos.distanceTo(FIRST.getCenter().add(0,0.8,0)) < 2) sawFirst = true;
                    if (pos.distanceTo(SECOND.getCenter().add(0,0.8,0)) < 2) sawSecond = true;
                }
                if (run == 2 && sawLaunch) {
                    server.submit(() -> BuildService.cancel(server.getPlayerList().getPlayers().getFirst())).join();
                    break;
                }
                if (first && !sawFirst || second && (!first || !sawSecond)) throw new AssertionError("Placed before drone reached the worksite");
                if (first && !second) landed = 1;
                if (!second || !mc.level.getBlockState(SECOND.above()).is(Blocks.OAK_DOOR)) return;
                if (!sawLaunch || landed != 1) throw new AssertionError("Missing takeoff or separate visits on run " + run + ": origin distance=" + launchDistance + ", launch=" + sawLaunch + ", landed=" + landed);
            }
            case 4 -> {
                if (ClientDroneSwarm.activeCount() != 0 || ticks < (run == 2 ? 95 : 10)) return;
                server.submit(() -> {
                    var p = server.getPlayerList().getPlayers().getFirst();
                    boolean cancelled = run == 2;
                    if (p.serverLevel().getBlockState(FIRST).isAir() != cancelled
                        || p.serverLevel().getBlockState(SECOND).isAir() != cancelled
                        || p.getInventory().countItem(Items.COBBLESTONE) != (cancelled ? 1 : 0)
                        || p.getInventory().countItem(Items.OAK_DOOR) != (cancelled ? 1 : 0))
                        throw new AssertionError("Wrong world or material settlement, run " + run);
                }).join();
                System.out.println("DRONE_CONSTRUCTION_OK run=" + run);
                if (++run == 3) { mc.stop(); return; }
                step = 0; ticks = 0; return;
            }
        }
        step++; ticks = 0;
    }

    private static Vec3 setup(ServerPlayer p) {
        var level = p.serverLevel();
        var server = p.server;
        p.setGameMode(GameType.SURVIVAL);
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"aibot survival tier 2");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"aibot survival drones " + (run == 0 ? 1 : 4));
        for (var target : List.of(FIRST,SECOND,STAND)) {
            level.getChunkAt(target);
            level.setBlockAndUpdate(target.above(),Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(target,Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(target.below(),Blocks.STONE.defaultBlockState());
        }
        p.teleportTo(STAND.getX()+0.5,STAND.getY(),STAND.getZ()+0.5);
        p.getInventory().clearContent();
        if (run == 0) {
            StationEntity.placeStructure(level,RACK,Direction.NORTH,true);
            StationEntity.placeExecutionUnit(level,UNIT,Direction.NORTH,true);
        }
        var rack = (StationEntity)level.getBlockEntity(RACK);
        var unit = (StationEntity)level.getBlockEntity(UNIT);
        if (!rack.wireless() || !unit.wireless()) throw new AssertionError("Test fixture requires wireless controllers");
        unit.setLinkedServer(RACK);
        var rackPower = (StationEntity)level.getBlockEntity(StationEntity.powerPos(RACK,Direction.NORTH));
        var coolant = (StationEntity)level.getBlockEntity(StationEntity.coolantPos(RACK,Direction.NORTH));
        var unitPower = (StationEntity)level.getBlockEntity(StationEntity.executorPowerPos(UNIT,Direction.NORTH));
        rackPower.insert(Math.min(16000, rackPower.room()));
        unitPower.insert(Math.min(16000, unitPower.room()));
        coolant.changeFluid(false, Math.max(0, StationEntity.BUCKET - coolant.fluid(false)));
        for (var bay : unit.executorDroneBays()) bay.clearContent();
        unit.executorDroneBays().getFirst().setItem(0,new ItemStack(StationBlocks.DRONE.get()));
        var wireless = new ItemStack(StationBlocks.REMOTE.get());
        wireless.set(DataComponents.LODESTONE_TRACKER,new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(),RACK)),false));
        p.getInventory().setItem(1,wireless);
        p.getInventory().setItem(3,new ItemStack(Items.COBBLESTONE));
        p.getInventory().setItem(4,new ItemStack(Items.OAK_DOOR));
        if (run == 0) p.getInventory().setItem(0,new ItemStack(StationBlocks.CREATIVE_REMOTE.get()));
        p.getInventory().selected = run == 0 ? 0 : 1;
        p.getMainHandItem().use(level,p,InteractionHand.MAIN_HAND);
        return run == 0 ? p.position().add(0,p.getBbHeight()*0.72,0) : unit.executorDroneLaunchPos().getCenter();
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<JsonObject> send(JsonObject msg) throws ReflectiveOperationException {
        String call = UUID.randomUUID().toString();
        var result = new CompletableFuture<JsonObject>();
        var field = ClientMod.class.getDeclaredField("toolResults");
        field.setAccessible(true);
        ((Map<String, CompletableFuture<JsonObject>>)field.get(null)).put(call,result);
        msg.addProperty("call",call);
        NetworkManager.sendToServer(new Wire.Up(msg.toString()));
        return result;
    }
}

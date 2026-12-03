package top.goldgom.aibotassist.coolingtest;

import com.google.gson.JsonObject;
import dev.architectury.networking.NetworkManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.*;

@EventBusSubscriber(modid="aibotassist_cooling_test", value=Dist.CLIENT)
public final class RackScreenClientSmoke {
    private static final BlockPos RACK = new BlockPos(32, 165, 32);
    private static final BlockPos EXEC = RACK.west(9);
    private static final UUID RUN = UUID.randomUUID();
    private static int step, ticks;

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("aibotassist.rackScreenSmoke")) return;
        var mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (mc.level == null || mc.player == null || server == null || mc.getOverlay() != null) return;
        mc.options.pauseOnLostFocus = false;
        if (mc.screen != null) mc.setScreen(null);
        mc.options.hideGui = true;
        if (++ticks > 500) throw new AssertionError("Screen telemetry timeout at step " + step);
        var rack = mc.level.getBlockEntity(RACK) instanceof StationEntity r ? r : null;
        switch (step) {
            case 0 -> server.submit(() -> {
                var p = server.getPlayerList().getPlayers().getFirst();
                var level = p.serverLevel();
                p.setGameMode(GameType.CREATIVE);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"aibot survival tier 2");
                level.setDayTime(1000);
                for (var pos : BlockPos.betweenClosed(RACK.offset(-20,-1,-14),RACK.offset(17,-1,15)))
                    level.setBlockAndUpdate(pos,Blocks.SMOOTH_STONE.defaultBlockState());
                // The fixture reopens the same test world and ends with a grade-three rack.
                StationBlocks.UPDATING_FORMED.set(true);
                try {
                    for (var part : StationEntity.blueprintForGrade(Direction.NORTH,3)) {
                        var pos = StationEntity.offset(RACK,Direction.NORTH,part.side(),part.up(),part.depth());
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                } finally {
                    StationBlocks.UPDATING_FORMED.set(false);
                }
                StationEntity.placeStructure(level,RACK,Direction.NORTH,true);
                StationEntity.placeExecutionUnit(level,EXEC,Direction.NORTH,true);
                var supply = (StationEntity) level.getBlockEntity(StationEntity.powerPos(RACK,Direction.NORTH));
                supply.insert(supply.room());
                var coolant = (StationEntity) level.getBlockEntity(StationEntity.coolantPos(RACK,Direction.NORTH));
                coolant.changeFluid(false,coolant.fluidCapacity()-coolant.fluid(false));
                var execPower = (StationEntity) level.getBlockEntity(StationEntity.executorPowerPos(EXEC,Direction.NORTH));
                execPower.insert(execPower.room());
                p.getInventory().clearContent();
                var remote = new ItemStack(StationBlocks.REMOTE.get());
                remote.set(DataComponents.LODESTONE_TRACKER,new LodestoneTracker(java.util.Optional.of(GlobalPos.of(level.dimension(),RACK)),false));
                p.getInventory().setItem(0,remote);
                p.getInventory().selected=0;
                remote.use(level,p,InteractionHand.MAIN_HAND);
                camera(p,4.0,3.0,-6.8);
            }).join();
            case 1 -> {
                if (ticks < 35 || rack == null || rack.visualGrade() != 1 || !rack.visualOnline()) return;
                if (!rack.screenModel().isEmpty()) throw new AssertionError("Unexpected idle model");
                capture(mc,"idle-rack");
                server.submit(() -> camera(server.getPlayerList().getPlayers().getFirst(), 0.35,1.45,-3.5)).join();
                call(true,"anthropic/claude-sonnet-4-5");
            }
            case 2 -> {
                if (ticks < 18 || rack == null || !rack.screenModel().equals("claude")) return;
                capture(mc,"claude");
                call(false,"");
                call(true,"router/ds-v4-flash");
            }
            case 3 -> {
                if (ticks < 18 || rack == null || !rack.screenModel().equals("deepseek")) return;
                capture(mc,"deepseek");
                call(false,"");
                call(true,"custom/local-model");
            }
            case 4 -> {
                if (ticks < 12 || rack == null || !rack.screenModel().equals("generic")) return;
                call(false,"");
            }
            case 5 -> {
                if (ticks < 18 || rack == null || !rack.screenModel().isEmpty()) return;
                capture(mc,"idle-screen");
                server.submit(() -> {
                    var p = server.getPlayerList().getPlayers().getFirst();
                    var remote = new ItemStack(StationBlocks.CREATIVE_REMOTE.get());
                    p.getInventory().setItem(1,remote);
                    p.getInventory().selected=1;
                    remote.use(p.level(),p,InteractionHand.MAIN_HAND);
                }).join();
                call(true,"anthropic/claude-sonnet-4-5");
            }
            case 6 -> {
                if (ticks < 25 || rack == null) return;
                if (!rack.screenModel().isEmpty()) throw new AssertionError("Portable inference lit a nearby rack");
                call(false,"");
                server.submit(() -> {
                    var p = server.getPlayerList().getPlayers().getFirst();
                    StationEntity.placeStructure(p.serverLevel(),RACK,Direction.NORTH,3,true);
                    camera(p,7,6,-8.5);
                }).join();
            }
            case 7 -> {
                if (ticks < 35 || rack == null || rack.visualGrade() != 3) return;
                capture(mc,"grade-three");
                server.submit(() -> {
                    var level = server.overworld();
                    var controller = (StationEntity) level.getBlockEntity(RACK);
                    for (var part : StationEntity.blueprintForGrade(Direction.NORTH,3)) {
                        var pos = StationEntity.offset(RACK,Direction.NORTH,part.side(),part.up(),part.depth());
                        if (level.getBlockState(pos).is(StationBlocks.POWER.get()))
                            ((StationEntity)level.getBlockEntity(pos)).setTransferredAmount(0);
                    }
                    controller.syncVisualState(level,true);
                }).join();
            }
            case 8 -> {
                if (ticks < 15 || rack == null || rack.visualOnline() || !rack.screenModel().isEmpty()) return;
                System.out.println("RACK_SCREEN_OK idle claude deepseek generic end portable grade-three offline");
                mc.stop();
            }
            default -> { return; }
        }
        step++; ticks=0;
    }

    private static void camera(ServerPlayer p, double dx, double dy, double dz) {
        double x = RACK.getX()+0.5+dx, y=RACK.getY()+dy, z=RACK.getZ()+0.5+dz;
        double frontDistance=-0.486-dz;
        float yaw=(float)Math.toDegrees(Math.atan2(dx,frontDistance));
        float pitch=(float)Math.toDegrees(Math.atan2(dy+p.getEyeHeight()-1.55,Math.hypot(dx,frontDistance)));
        p.getAbilities().flying=true;
        p.onUpdateAbilities();
        p.connection.teleport(x,y,z,yaw,pitch);
    }

    private static void call(boolean start,String model) {
        var msg=new JsonObject();
        msg.addProperty("action", start?"api_station_begin":"api_station_end");
        msg.addProperty("call",UUID.randomUUID().toString());
        msg.addProperty("run",RUN.toString());
        msg.addProperty("model",model);
        msg.addProperty("child",false);
        NetworkManager.sendToServer(new Wire.Up(msg.toString()));
    }

    private static void capture(Minecraft mc,String name) throws Exception {
        var out=Files.createDirectories(Path.of("rack-screen")).resolve(name+".png");
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {image.writeToFile(out.toFile());}
    }
}

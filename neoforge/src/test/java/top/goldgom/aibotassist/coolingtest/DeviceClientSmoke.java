package top.goldgom.aibotassist.coolingtest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.client.Screenshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.*;
import top.goldgom.aibotassist.client.*;

@EventBusSubscriber(modid="aibotassist_cooling_test",value=Dist.CLIENT)
public final class DeviceClientSmoke {
    private static int index, phase, elapsed;
    private static BlockPos pos;
    private static boolean done;
    private static final List<String> seen=new ArrayList<>();

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("aibotassist.deviceSmoke") || done) return;
        var mc=Minecraft.getInstance();
        var server=mc.getSingleplayerServer();
        if(mc.level==null || mc.player==null || server==null || mc.getOverlay()!=null) return;
        while (index < UtilityDevice.values().length && !UtilityDevice.values()[index].hasControlPanel()) index++;
        if (index==UtilityDevice.values().length) {
            done=true;
            System.out.println("DEVICE_SMOKE_OK "+seen);
            mc.stop();
            return;
        }
        var type=UtilityDevice.values()[index];
        if (++elapsed>240) throw new AssertionError("Timed out at "+type+"/"+phase+" screen="+mc.screen);
        switch(phase) {
            case 0 -> {
                if(index==0) {
                    verifySystemCompletions(mc);
                    verifyCableHasNoPanel(mc);
                }
                server.submit(()->{
                    var player=server.getPlayerList().getPlayers().getFirst();
                    var world=player.serverLevel();
                    pos=player.blockPosition().above(2).east(1);
                    var block=BuiltInRegistries.BLOCK.get(ResourceLocation.parse(type.id()));
                    world.setBlockAndUpdate(pos,block.defaultBlockState());
                    if (type==UtilityDevice.GENERATOR) {
                        player.getInventory().clearContent();
                        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Items.COAL,3));
                    }
                    world.getBlockState(pos).useWithoutItem(world,player,new BlockHitResult(pos.getCenter(),Direction.WEST,pos,false));
                }).join();
            }
            case 1 -> {
                if(mc.screen==null || !mc.screen.getClass().getSimpleName().equals("DeviceControlScreen")) return;
                String expected=BuiltInRegistries.ITEM.get(ResourceLocation.parse(type.id())).getDescription().getString();
                if(!expected.equals(mc.screen.getTitle().getString()))throw new AssertionError("Wrong device title");
                press(mc,"aibotassist.device.stop");
            }
            case 2 -> {
                if(button(mc,Component.translatable("aibotassist.device.start").getString())==null) return;
                boolean paused=server.submit(()->server.overworld().getBlockEntity(pos).saveWithoutMetadata(server.registryAccess()).getBoolean("DevicePaused")).join();
                if(!paused) throw new AssertionError("Pause did not reach the server");
                if(type==UtilityDevice.GENERATOR) press(mc,"aibotassist.device.load_fuel");
                else {
                    var label=Component.translatable("aibotassist.device.output",Component.translatable("aibotassist.device.dir.north")).getString();
                    Objects.requireNonNull(button(mc,label)).onPress();
                }
            }
            case 3 -> {
                if (!Objects.requireNonNull(button(mc,Component.translatable("aibotassist.device.start").getString())).active) return;
                boolean changed=server.submit(()->{
                    var machine=(StationEntity)server.overworld().getBlockEntity(pos);
                    return type==UtilityDevice.GENERATOR ? machine.getItem(0).getCount()==3
                        : machine.getBlockState().getValue(BlockStateProperties.FACING)!=Direction.NORTH;
                }).join();
                if(!changed || elapsed < 8) return;
                capture(mc,type.path+"-panel");
                if(type==UtilityDevice.GENERATOR) press(mc,"aibotassist.device.unload");
            }
            case 4 -> {
                if (!Objects.requireNonNull(button(mc,Component.translatable("aibotassist.device.start").getString())).active) return;
                if(type==UtilityDevice.GENERATOR && !server.submit(()->((StationEntity)server.overworld().getBlockEntity(pos)).getItem(0).isEmpty()
                        && server.getPlayerList().getPlayers().getFirst().getInventory().countItem(Items.COAL)==3).join()) return;
                press(mc,"aibotassist.device.start");
            }
            case 5 -> {
                if(button(mc,Component.translatable("aibotassist.device.stop").getString())==null) return;
                press(mc,"aibotassist.device.guide");
            }
            case 6 -> {
                if(mc.screen==null || !mc.screen.getClass().getSimpleName().equals("GuidePanel")) return;
                var steps=DeviceLesson.steps(type);
                if(steps.size()!=3 || steps.get(0).text().startsWith("aibotassist.")) throw new AssertionError("Missing localized device tutorial");
                boolean nativePonder=dev.architectury.platform.Platform.isModLoaded("create");
                var field=mc.screen.getClass().getDeclaredField("scene");
                field.setAccessible(true);
                var scene=(GuideScene)field.get(mc.screen);
                if((scene!=null)!=nativePonder)throw new AssertionError("Wrong playback engine for "+type);
                if(scene!=null) {
                    scene.seek(140);
                    if(scene.time()<130)throw new AssertionError("Could not seek device guide");
                    var bridge=Class.forName("top.goldgom.aibotassist.client.compat.PonderGuide");
                    var spec=new GuideSpec("ponder",type.id(),1,"","",List.of());
                    var indexed=(GuideScene)bridge.getMethod("player",GuideSpec.class,List.class).invoke(null,spec,List.of());
                    if(indexed==null || indexed.duration()<200 || indexed.duration()>400)throw new AssertionError("Missing item-indexed device storyboard "+type);
                    indexed.close();
                }
            }
            case 7 -> {
                if (elapsed<8) return;
                capture(mc,type.path+"-guide");
                boolean nativePonder=dev.architectury.platform.Platform.isModLoaded("create");
                mc.screen.onClose();
                if(mc.screen==null || !mc.screen.getClass().getSimpleName().equals("DeviceControlScreen")) throw new AssertionError("Lost control screen after guide");
                mc.screen.onClose();
                seen.add(type.path+(nativePonder?" (Ponder)":" (standalone)"));
                index++; phase=0;elapsed=0;return;
            }
        }
        phase++;elapsed=0;
    }

    private static void capture(Minecraft mc,String name) throws IOException {
        Path path=Files.createDirectories(Path.of("device-pages")).resolve(name+".png");
        try (var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(path.toFile());
        }
    }

    private static void verifySystemCompletions(Minecraft mc) {
        top.goldgom.aibotassist.api.client.AgentClientExtensions.register("ime_device_probe","Probe",
            b->b.word("星图探测仪"));
        var overlay=new InputMethodOverlay();
        var box=overlay.register(new net.minecraft.client.gui.components.EditBox(mc.font,12,82,190,20,Component.empty()),false);
        box.setFocused(true);
        var graphics=new net.minecraft.client.gui.GuiGraphics(mc,mc.renderBuffers().bufferSource());
        for(char ch : "帮我放星图".toCharArray()) {
            if(overlay.onCharTyped(box,ch,0) || !box.charTyped(ch,0))throw new AssertionError("Native text was intercepted");
        }
        overlay.render(graphics,mc.font,330,220,0,0,box);
        if(!visible(overlay))throw new AssertionError("Missing post-commit mod completions");
        overlay.onKeyPressed(box,org.lwjgl.glfw.GLFW.GLFW_KEY_T,0,0);
        overlay.render(graphics,mc.font,330,220,0,0,box);
        if(visible(overlay))throw new AssertionError("Game popup remained open as a new system composition began");
        for(char ch : "探测".toCharArray()) {
            overlay.onCharTyped(box,ch,0);
            box.charTyped(ch,0);
        }
        overlay.render(graphics,mc.font,330,220,0,0,box);
        for(int y=40;y<82;y++) for(int x=5;x<325;x++) {
            if(overlay.overlapsOverlay(x,y)) overlay.onMouseClicked(box,x,y,0,()->box.setFocused(true));
            if(box.getValue().equals("帮我放星图探测仪")) return;
        }
        throw new AssertionError("Could not select the committed prefix completion");
    }

    private static void verifyCableHasNoPanel(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        var player = mc.player;
        var positions = List.of(new BlockPos(12, 2, 2), new BlockPos(13, 2, 2), new BlockPos(14, 2, 2));
        var blocks = List.of(StationBlocks.ENERGY_PIPE.get(), StationBlocks.ITEM_PIPE.get(), StationBlocks.PIPE.get());
        server.submit(() -> {
            var world = server.overworld();
            for (int i = 0; i < positions.size(); i++) world.setBlockAndUpdate(positions.get(i), blocks.get(i).defaultBlockState());
        }).join();
        for (BlockPos pos : positions) {
            var before = mc.screen;
            var result = mc.level.getBlockState(pos).useWithoutItem(mc.level, player,
                new BlockHitResult(pos.getCenter(), Direction.WEST, pos, false));
            if (result != net.minecraft.world.InteractionResult.PASS || mc.screen != before)
                throw new AssertionError("Cable interaction result=" + result + ", screen="
                    + (mc.screen == null ? "null" : mc.screen.getClass().getName()) + ": " + pos);
        }
    }

    private static boolean visible(InputMethodOverlay overlay) {
        for(int y=40;y<82;y++) for(int x=5;x<325;x++)
            if(overlay.overlapsOverlay(x,y)) return true;
        return false;
    }

    private static AbstractButton button(Minecraft mc,String label) {
        if(mc.screen==null)return null;
        return mc.screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast)
            .filter(b->b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }
    private static void press(Minecraft mc,String key) {
        Objects.requireNonNull(button(mc,Component.translatable(key).getString()),key).onPress();
    }
}

package top.goldgom.aibotassist.client.compat;

import java.util.*;
import net.createmod.ponder.api.registration.*;
import net.createmod.ponder.api.scene.*;
import net.createmod.ponder.foundation.*;
import net.createmod.ponder.foundation.ui.PonderUI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import top.goldgom.aibotassist.client.*;

public final class PonderGuide implements PonderPlugin {
    private static final ResourceLocation BASE = ResourceLocation.parse("aibotassist:workstation");
    public static void register(){PonderIndex.addPlugin(new PonderGuide());}
    public String getModId(){return "aibotassist";}
    @Override public void registerScenes(PonderSceneRegistrationHelper<ResourceLocation> helper) {
        if (!top.goldgom.aibotassist.api.client.AgentClientExtensions.builtinActive("create")) return;
        var serverItems = new ArrayList<>(List.of("operation_terminal","ascend_compute","power_management","energy_input","cooling_port",
            "data_module","item_exchange","wireless_controller","server_casing","cooling_column","server_glass","matrix_core","data_interface","data_link",
            "memory_vault","neural_bus","cryo_condenser",
            "creative_terminal","wireless_terminal"));
        var executorItems = new ArrayList<>(List.of("execution_unit","android_bay","servo_actuator","actuator_casing","actuator_glass",
            "drone_controller","drone_bay","micro_robot","vision_sensor","swarm_drone","crafting_module"));
        serverItems.add(top.goldgom.aibotassist.StationChip.ORCHESTRATION.id());
        for (var device : top.goldgom.aibotassist.UtilityDevice.values()) {
            helper.addStoryBoard(ResourceLocation.parse(device.id()), BASE, (scene,util)->
                program(scene,util,DeviceLesson.steps(device),device.path,true,false));
        }
        for (String part : serverItems)
            helper.addStoryBoard(ResourceLocation.fromNamespaceAndPath("aibotassist",part), BASE,
                (scene,util)->program(scene,util,StationLesson.steps(),"workstation",true,true));
        for (String part : executorItems)
            helper.addStoryBoard(ResourceLocation.fromNamespaceAndPath("aibotassist",part), BASE,
                (scene,util)->program(scene,util,StationLesson.executorSteps(),"execution_unit",true,false));
    }
    private static void program(SceneBuilder scene, SceneBuildingUtil util, List<GuideSpec.Step> steps, String sceneId, boolean captions, boolean station) {
        String title = !captions ? "Chat" : station ? "AI Workstation" : GuideRecipes.stack("aibotassist:"+sceneId).getHoverName().getString();
        scene.title(sceneId,title);
        scene.configureBasePlate(0,0,7);
        scene.showBasePlate();
        scene.scaleSceneView(.85f);
        for (int index=0;index<steps.size();index++) {
            var step=steps.get(index);
            scene.addKeyframe();
            for (var cell:step.blocks()) {
                var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(cell.block())).orElseThrow();
                var pos=new BlockPos(cell.x(),cell.y(),cell.z());
                var state=block.defaultBlockState();
                var face=Direction.byName(cell.facing());
                if (face!=null) {
                    if (state.hasProperty(BlockStateProperties.FACING)) state=state.setValue(BlockStateProperties.FACING,face);
                    else if (face.getAxis().isHorizontal() && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))
                        state=state.setValue(BlockStateProperties.HORIZONTAL_FACING,face);
                }
                scene.world().setBlock(pos,state,false);
                scene.world().showSection(util.select().position(pos),Direction.DOWN);
            }
            if (station && index>=3) {
                String item=switch(index) {
                    case 3 -> "minecraft:water_bucket";
                    case 5 -> "aibotassist:wireless_terminal";
                    default -> "";
                };
                var target=index==3?new BlockPos(1,2,3):new BlockPos(3,1,1);
                var control=scene.overlay().showControls(net.minecraft.world.phys.Vec3.atCenterOf(target).add(0,.6,0),
                    net.createmod.catnip.math.Pointing.DOWN,65).rightClick();
                if(!item.isEmpty())control.withItem(GuideRecipes.stack(item));
                if(index==6)control.whileSneaking();
            }
            if (captions) scene.overlay().showText(72).text(step.text());
            scene.idle(80);
        }
        scene.markAsFinished();
    }
    public static GuideScene player(GuideSpec spec,List<GuideSpec.Step> steps) {
        List<PonderScene> scenes;
        var id=ResourceLocation.parse(spec.item());
        if (steps.isEmpty()) {
            scenes=PonderIndex.getSceneAccess().compile(id);
        } else {
            var entry=new PonderStoryBoardEntry((s,u)->program(s,u,steps,"chat_story",false,spec.steps().isEmpty() && GuideSpec.TERMINAL.equals(spec.item())),"aibotassist",BASE,id);
            scenes=PonderIndex.getSceneAccess().compile(List.of(entry));
        }
        return scenes.isEmpty() ? null : new Playlist(scenes);
    }

    private static final class Playlist implements GuideScene {
        final List<PonderScene> sequence;
        int page;
        Embedded player;
        Playlist(List<PonderScene> scenes) {sequence=scenes;player=new Embedded(scenes.getFirst());}
        private void select(int index) {
            if (page!=index){player.removed();page=index;player=new Embedded(sequence.get(page));}
            sequence.get(page).begin();
        }
        public void close(){player.removed();}
        public void draw(GuiGraphics g,int w,int h,float delta){player.draw(g,w,h,delta);}
        public int duration(){return sequence.stream().mapToInt(PonderScene::getTotalTime).sum();}
        public int time(){return sequence.subList(0,page).stream().mapToInt(PonderScene::getTotalTime).sum()+sequence.get(page).getCurrentTime();}
        public void advance(){
            var scene=sequence.get(page);
            if (scene.getCurrentTime()+1>=scene.getTotalTime() && page+1<sequence.size()) {
                select(page+1);
            } else scene.tick();
        }
        public void seek(int at){
            int index=0;
            while(index+1<sequence.size() && at>=sequence.get(index).getTotalTime()) at-=sequence.get(index++).getTotalTime();
            select(index);
            var scene=sequence.get(page);
            scene.seekToTime(Math.max(0,Math.min(at,scene.getTotalTime()-1)));
        }
    }

    private static final class Embedded extends PonderUI {
        Embedded(PonderScene scene) {super(List.of(scene));init(Minecraft.getInstance(),340,216);}
        void draw(GuiGraphics g,int w,int h,float delta){
            float scale=Math.min(w/340f,h/216f);
            g.pose().pushPose();
            try {
                g.pose().translate((w-340*scale)/2,(h-216*scale)/2,0);
                g.pose().scale(scale,scale,1);
                // Render the native scene in the chat viewport. Keep its menus and screen stack independent.
                renderScene(g,-100,-100,0,delta);
                getActiveScene().renderOverlay(this,g,delta);
            } finally {g.pose().popPose();}
        }
    }
}

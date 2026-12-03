package top.goldgom.aibotassist.test;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import top.goldgom.aibotassist.client.*;

public final class MapClientScenario {
    private static int ticks;
    private static boolean displayed;
    private static AgentChatScreen chatWithMap;
    private static net.minecraft.client.gui.screens.Screen largeMap;
    private static java.util.concurrent.CompletableFuture<JsonObject> serverResult;
    private static java.util.concurrent.CompletableFuture<Void> vocabularyReload;
    private static String initialLanguage;
    private static int originalMode, targetMode, modeWait;
    private static net.minecraft.core.BlockPos testTerminal;
    private static final String VOCABULARY_PACK = "aibotassist-ime-test";
    public static void tick() throws Exception {
        if(Boolean.getBoolean("aibotassist.hardwareSmoke")) { DataProfileClientScenario.tick(); return; }
        if(!Boolean.getBoolean("aibotassist.mapSmoke"))return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || mc.getOverlay()!=null || !ClientSessions.ready())return;
        if (vocabularyReload != null) {
            if (!vocabularyReload.isDone()) return;
            vocabularyReload.join();
            vocabularyReload = null;
        }
        ++ticks;
        if(!dev.architectury.platform.Platform.isModLoaded("journeymap")){
            String id=dev.architectury.platform.Platform.isModLoaded("xaeroworldmap")?"xaeroworldmap":"xaerominimap";
            if(ticks%40==0){
                var args=new JsonObject();var marks=new JsonArray();var label=new JsonObject();
                label.addProperty("x",mc.player.getBlockX()+4);label.addProperty("z",mc.player.getBlockZ()+4);
                label.addProperty("label","营地");marks.add(label);args.add("annotations",marks);
                var result=AgentClientExtensions.active(id).operations().get(id+":show").handler().execute(args);
                if(result.get("native_pixels").getAsInt()>0){
                    Path dir=Files.createDirectories(Path.of("map-smoke"));
                    Files.writeString(dir.resolve(id+"-standalone.json"),result.toString());
                    mc.setScreen(new AgentChatScreen());displayed=true;
                } else if(ticks>=1200)throw new AssertionError("Standalone provider returned no terrain: "+id);
            }
            if(displayed && ticks%40==4){
                try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(Path.of("map-smoke/"+id+"-standalone.png").toFile());}
                mc.stop();
            }
            return;
        }
        if (ticks == 1) {
            checkCandidate("stjsmk", "昇腾计算模块", true);
            var pack = mc.getResourcePackDirectory().resolve(VOCABULARY_PACK);
            Files.createDirectories(pack.resolve("assets/aibotassist/lang"));
            Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":34,\"description\":\"IME reload test\"}}");
            Files.writeString(pack.resolve("assets/aibotassist/lang/zh_cn.json"),
                "{\"block.aibotassist.ascend_compute\":\"星图铝芯\"}");
            mc.getResourcePackRepository().reload();
            if (!mc.getResourcePackRepository().addPack("file/" + VOCABULARY_PACK)) throw new AssertionError("Missing IME pack");
            initialLanguage = mc.getLanguageManager().getSelected();
            mc.getLanguageManager().setSelected("en_us");
            vocabularyReload = mc.reloadResourcePacks();
        } else if (ticks == 2) {
            checkCandidate("xingtulvxin", "星图铝芯", true);
            checkCandidate("stjsmk", "昇腾计算模块", false);
            if (!mc.getResourcePackRepository().removePack("file/" + VOCABULARY_PACK)) throw new AssertionError("IME pack still inactive");
            mc.getLanguageManager().setSelected(initialLanguage);
            vocabularyReload = mc.reloadResourcePacks();
        } else if (ticks == 3) {
            checkCandidate("xingtulvxin", "星图铝芯", false);
            checkCandidate("stjsmk", "昇腾计算模块", true);
        }
        if(ticks==10) {
            var settings=new SettingsScreen(null); mc.setScreen(settings);
            press(settings,"aibotassist.settings.tab_server");
            for(int i=1;i<=3;i++) if(button(settings,"aibotassist.survival.tier"+i)!=null) originalMode=i;
            if(originalMode==0) throw new AssertionError("No named game mode in server settings");
            press(settings,"aibotassist.survival.tier"+originalMode);
            for(int i=1;i<=3;i++) if(button(mc.screen,"aibotassist.survival.tier"+i)==null) throw new AssertionError("Missing game mode "+i);
            // The hard mode combines the former execution and cluster paths.
            targetMode=originalMode==3?1:3;
            press(mc.screen,"aibotassist.survival.tier"+targetMode);
        } else if(ticks==11 || ticks==16) {
            int expected=ticks==11?targetMode:originalMode;
            if(button(mc.screen,"aibotassist.survival.tier"+expected)==null) {
                if(++modeWait>100)throw new AssertionError("Mode selection was not applied by the server");
                ticks--;return;
            }
            modeWait=0;
            mc.setScreen(null);
        } else if(ticks==12) {
            var server=mc.getSingleplayerServer();server.submit(()->{
                var player=server.getPlayerList().getPlayers().getFirst();var world=player.serverLevel();
                testTerminal=net.minecraft.core.BlockPos.findClosestMatch(player.blockPosition().above(2),2,1,world::isEmptyBlock)
                    .orElseThrow(()->new AssertionError("No free test terminal position"));
                world.setBlockAndUpdate(testTerminal,top.goldgom.aibotassist.StationBlocks.TERMINAL.get().defaultBlockState());
                player.setShiftKeyDown(true);
                try {
                    world.getBlockState(testTerminal).useWithoutItem(world,player,new net.minecraft.world.phys.BlockHitResult(
                        testTerminal.getCenter(),net.minecraft.core.Direction.UP,testTerminal,false));
                } finally {player.setShiftKeyDown(false);}
            }).join();
        } else if(ticks==13) {
            if(mc.screen==null || button(mc.screen,"aibotassist.station.inventory")==null) {
                if(++modeWait>100)throw new AssertionError("Workstation panel did not open");
                ticks--;return;
            }
            modeWait=0;
            press(mc.screen,"aibotassist.station.inventory");
        } else if(ticks==14) {
            if(!(mc.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu) || menu.getRowCount()!=3) {
                if(++modeWait>100)throw new AssertionError("Workstation inventory did not open");
                ticks--;return;
            }
            mc.player.closeContainer();
            var server=mc.getSingleplayerServer();server.submit(()->server.getPlayerList().getPlayers().getFirst().serverLevel().removeBlock(testTerminal,false)).join();
        } else if(ticks==15) {
            var settings=new SettingsScreen(null);mc.setScreen(settings);
            press(settings,"aibotassist.settings.tab_server");
            press(settings,"aibotassist.survival.tier"+targetMode);
            press(mc.screen,"aibotassist.survival.tier"+originalMode);
        }
        if(ticks==90){
            String testMod="map_example";
            AgentClientExtensions.register(testMod,"Extension API test",b->{
                b.word("矿区巡检");
                b.skill("field_notes",top.goldgom.aibotassist.api.AgentCapability.PERCEPTION,"Field notes","Survey a map",List.of("survey"),"Use a survey marker.");
                b.operation("survey",top.goldgom.aibotassist.api.AgentCapability.PERCEPTION,"Report the survey count","{count}",args->{
                    var out=new JsonObject();out.addProperty("status","completed");out.add("count",args.get("count"));return out;
                });
            });
            AgentClientExtensions.registerBuiltin(testMod,"Unused fallback",b->{});
            checkCandidate("kqxj", "矿区巡检", true);
            var args=new JsonObject();args.addProperty("id","map_example:survey");args.addProperty("arguments","{\"count\":3}");
            var receipt=ClientIntegrations.request("run_extension",args,()->true);
            if(receipt.get("count").getAsInt()!=3)throw new AssertionError(receipt.toString());
            var query=new JsonObject();query.addProperty("name","map_example:field_notes");
            if(!"api".equals(ClientIntegrations.request("read_skill",query,()->true).get("source").getAsString()))throw new AssertionError("API skill");
            var server=mc.getSingleplayerServer();
            serverResult=server.submit(()->{
                var player=server.getPlayerList().getPlayers().getFirst();
                top.goldgom.aibotassist.api.AgentServerExtensions.register(testMod,"survey",top.goldgom.aibotassist.api.AgentCapability.PERCEPTION,"Survey","{}",top.goldgom.aibotassist.api.AgentServerExtensions.Access.PLAYER,
                    p->p==player,(p,a)->{var result=new JsonObject();result.addProperty("status","completed");return result;});
                top.goldgom.aibotassist.ServerApiService.sendPolicy(player);
                try{return top.goldgom.aibotassist.api.AgentServerExtensions.execute(player,args);}
                catch(Exception e){throw new IllegalStateException(e);}
            });
        }
        if(ticks==180){
            requireDone(serverResult.join());
            var catalog=ClientIntegrations.request("list_extensions",new JsonObject(),()->true);
            if(!catalog.getAsJsonObject("server_operations").has("map_example:survey"))throw new AssertionError("Server extension missing from client catalog");
            for(String id:List.of("journeymap","xaerominimap","xaeroworldmap")){
                if(id.equals("xaeroworldmap"))AgentClientExtensions.setDisabled(Set.of("xaerominimap"));
                var ext=Objects.requireNonNull(AgentClientExtensions.active(id),id);
                var op=ext.operations().get(id+":waypoints").handler();
                String scope=op.execute(new JsonObject()).get("scope").getAsString();
                var args=new JsonObject();args.addProperty("scope",scope);
                args.addProperty("action","add");args.addProperty("name","Map smoke "+ticks);
                args.addProperty("x",mc.player.getBlockX()+12);args.addProperty("y",mc.player.getBlockY());args.addProperty("z",mc.player.getBlockZ()+8);
                var stale=args.deepCopy();stale.addProperty("scope","old-world");
                if(!op.execute(stale).get("status").getAsString().equals("rejected"))throw new AssertionError("stale scope");
                requireDone(op.execute(args));
                var point=find(op,args.get("name").getAsString());
                args.addProperty("id",point.get("id").getAsString());
                args.addProperty("action","rename");args.addProperty("name","矿区 Mine");
                requireDone(op.execute(args));
                point=find(op,"矿区 Mine");
                var render=ext.operations().get(id+":show").handler().execute(new JsonObject());
                requireDone(render);
                if(render.get("markers").getAsInt()<1 || render.get("native_pixels").getAsInt()+render.get("loaded_pixels").getAsInt()==0)
                    throw new AssertionError(id+" "+render);
                var msg=ClientMod.chat.messages().getLast();
                var segment=(ChatCards.ExtensionCard)ChatCards.parse(msg.text()).getFirst();
                if(!segment.type().equals(id+":map"))throw new AssertionError("wrong card");
                args.addProperty("id",point.get("id").getAsString());args.addProperty("action","remove");requireDone(op.execute(args));
                if(rows(op).asList().stream().anyMatch(p->p.getAsJsonObject().get("id").equals(args.get("id"))))throw new AssertionError("waypoint remained");
                Path dir=Path.of("map-smoke");Files.createDirectories(dir);
                Files.writeString(dir.resolve(id+".json"),render.toString());
            }
            AgentClientExtensions.setDisabled(Set.of());
            var request=new JsonObject();
            var notes=new JsonArray();
            for(int i=0;i<2;i++){
                var note=new JsonObject();note.addProperty("x",mc.player.getBlockX()+12-i*32);
                note.addProperty("z",mc.player.getBlockZ()+8-i*22);note.addProperty("label",i==0?"入口":"补给站");notes.add(note);
            }
            request.add("annotations",notes);
            var journey=AgentClientExtensions.active("journeymap");
            int before=rows(journey.operations().get("journeymap:waypoints").handler()).size();
            var result=journey.operations().get("journeymap:show").handler().execute(request);
            if(!result.get("requested_native_tile").getAsBoolean() || result.get("annotations").getAsInt()!=2
                || before!=rows(journey.operations().get("journeymap:waypoints").handler()).size())
                throw new AssertionError("Native tile request or transient labels: "+result);
            var posted=(ChatCards.ExtensionCard)ChatCards.parse(ClientMod.chat.messages().getLast().text()).getFirst();
            if(posted.data().get("size").getAsInt()!=192 || !posted.data().getAsJsonArray("marks").get(0).getAsJsonObject().get("ai").getAsBoolean())
                throw new AssertionError("Missing full resolution map or AI annotation");
            mc.setScreen(new AgentChatScreen());displayed=true;
        }
        if(ticks==190 && displayed){
            var chat=(AgentChatScreen)mc.screen;
            var composer = chat.children().stream().filter(net.minecraft.client.gui.components.EditBox.class::isInstance)
                .map(net.minecraft.client.gui.components.EditBox.class::cast).findFirst().orElseThrow();
            chat.setFocused(composer);
            String draft = composer.getValue();
            composer.setValue("");
            for (char key : "kqxj stjsmk zlxz ".toCharArray()) chat.charTyped(key, 0);
            if (!composer.getValue().equals("矿区巡检昇腾计算模块整理箱子")) throw new AssertionError("IME chat input: " + composer.getValue());
            composer.setValue(draft);
            var dir=Path.of("map-smoke");Files.createDirectories(dir);
            try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(dir.resolve("chat.png").toFile());}
            chatWithMap=chat;
            if(!chat.mouseClicked(50,chat.height-100,0) || !mc.screen.getClass().getSimpleName().equals("TerrainMapScreen"))
                throw new AssertionError("inline map click did not enlarge map");
            largeMap=mc.screen;
        }
        if(ticks==192 && displayed){
            try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(Path.of("map-smoke/enlarged.png").toFile());}
            if(!largeMap.mouseScrolled(largeMap.width*.4,largeMap.height*.5,0,1))throw new AssertionError("wheel did not zoom");
            largeMap.mouseClicked(largeMap.width*.4,largeMap.height*.5,0);
            largeMap.mouseDragged(largeMap.width*.4+12,largeMap.height*.5+8,0,12,8);
            largeMap.mouseReleased(largeMap.width*.4+12,largeMap.height*.5+8,0);
            if(mc.screen!=largeMap)throw new AssertionError("drag opened editor");
        }
        if(ticks==194 && displayed){
            try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(Path.of("map-smoke/zoomed.png").toFile());}
            int x=(int)(largeMap.width*.4),y=largeMap.height/2;
            largeMap.mouseClicked(x,y,0);largeMap.mouseReleased(x,y,0);
            if(!mc.screen.getClass().getSimpleName().equals("WaypointEditor"))throw new AssertionError("map position did not open editor");
            var editor=mc.screen;
            var boxes=editor.children().stream().filter(net.minecraft.client.gui.components.EditBox.class::isInstance)
                .map(net.minecraft.client.gui.components.EditBox.class::cast).toList();
            boxes.getFirst().setValue("北门");boxes.get(1).setValue(Integer.toString(mc.player.getBlockY()));
            editor.mouseClicked(editor.width/2-60,editor.height/2+6,0);
            if(mc.screen!=largeMap)throw new AssertionError("map editor did not return to enlarged map");
            largeMap.onClose();
            if(mc.screen!=chatWithMap)throw new AssertionError("enlarged map did not return to chat");
            var op=AgentClientExtensions.active("journeymap").operations().get("journeymap:waypoints").handler();
            var pin=find(op,"北门");
            var remove=new JsonObject();remove.addProperty("action","remove");remove.addProperty("id",pin.get("id").getAsString());
            remove.add("scope",op.execute(new JsonObject()).get("scope"));requireDone(op.execute(remove));
        }
        if(ticks==195 && displayed){
            Path dir=Path.of("map-smoke");Files.createDirectories(dir);
            var settings=new SettingsScreen(mc.screen);
            mc.setScreen(settings);
            int w=Math.min(484,Math.min(520,settings.width-16)-24);
            settings.mouseClicked((settings.width-w)/2+w-12,31,0);
        }
        if(ticks==200 && displayed){
            Path dir=Path.of("map-smoke");
            try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(dir.resolve("extensions.png").toFile());}
            Files.writeString(dir.resolve("result.txt"),"JourneyMap, Xaero native and standalone chat pins passed");mc.stop();
        }
    }
    private static JsonArray rows(AgentClientExtensions.Operation op)throws Exception{return op.execute(new JsonObject()).getAsJsonArray("waypoints");}
    private static net.minecraft.client.gui.components.Button button(net.minecraft.client.gui.screens.Screen screen,String key) {
        if(screen==null)return null;
        String label=net.minecraft.network.chat.Component.translatable(key).getString();
        return screen.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
            .map(net.minecraft.client.gui.components.Button.class::cast).filter(b->b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }
    private static void press(net.minecraft.client.gui.screens.Screen screen,String key) {
        var b=button(screen,key);
        if(b==null || !b.active)throw new AssertionError("Unavailable button "+key);
        b.onPress();
    }
    private static void checkCandidate(String input, String text, boolean expected) {
        boolean found = PinyinEngine.get().query(input).candidates().stream().anyMatch(c -> c.text().equals(text));
        if (found != expected) throw new AssertionError("IME " + input + " -> " + text + ", expected " + expected);
    }
    private static JsonObject find(AgentClientExtensions.Operation op,String name)throws Exception{
        return rows(op).asList().stream().map(JsonElement::getAsJsonObject).filter(p->p.get("name").getAsString().equals(name)).findFirst().orElseThrow();
    }
    private static void requireDone(JsonObject value){if(!value.get("status").getAsString().equals("completed"))throw new AssertionError(value);}
}

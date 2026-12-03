package top.goldgom.aibotassist.coolingtest;

import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.client.*;

@EventBusSubscriber(modid="aibotassist_cooling_test", value=Dist.CLIENT)
public final class GuideClientSmoke {
    private static int frame, index;
    private static java.util.concurrent.CompletableFuture<com.google.gson.JsonObject> posted;
    private static java.util.concurrent.CompletableFuture<Void> jeiVerified;
    private static final List<GuideSpec> cards=List.of(GuideSpec.station(),
        new GuideSpec("ponder","minecraft:piston",1,"","Live scene",List.of(
            new GuideSpec.Step("A piston facing up",List.of(new GuideSpec.Cell("minecraft:piston",3,1,3,"up"))))),
        new GuideSpec("recipe_view","minecraft:piston",1,"","",List.of()),
        new GuideSpec("craft_tree","minecraft:piston",8,"","",List.of()),
        new GuideSpec("recipe_view","aibotassist:operation_terminal",1,"aibotassist:multiblock/grade_2","",List.of()));
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("aibotassist.guideSmoke")) return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || mc.getOverlay()!=null)return;
        if (index >= cards.size()) {
            Path out = Path.of("guide-smoke");
            Files.createDirectories(out);
            frame++;
            if (frame == 208) {
                if (ClientSessions.ready() && ClientSessions.sessions().size() < 2) {
                    ClientSessions.renameSession(ClientSessions.activeSessionId(), "机械动力洗矿产线");
                    ClientSessions.createSession("Mek核电站规划");
                }
            } else if (frame == 212) {
                if (!ClientMod.showServerStatusUi()) throw new AssertionError("Mode 3 server status button was not enabled");
                if (ClientSessions.sessions().size() < 2) throw new AssertionError("Multi-session list did not persist 2 sessions");
                ClientMod.chat.append(AgentChatState.Role.USER, "帮我检查当前三阶超算服务器的冷却水路与无人机机库状态");
                ClientMod.chat.append(AgentChatState.Role.ASSISTANT,
                    "已核实：低温冷凝器与 6 向流体管道回路正常，机库已装载 16 架工程蜂群无人机。\n参考：[NeoForge 官方文档](https://docs.neoforged.net/) · 接口：https://openai.goldgom.top/v1");
            } else if (frame == 216) {
                if (!(mc.screen instanceof AgentChatScreen chatScreen))
                    throw new AssertionError("Expected AgentChatScreen, got: " + mc.screen);
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("chat-sidebar.png").toFile());
                }
                // Verify rendered clickable links hit-test & click -> ConfirmLinkScreen -> return to AgentChatScreen
                var findLink = AgentChatScreen.class.getDeclaredMethod("findLinkUrlAt", double.class, double.class);
                findLink.setAccessible(true);
                int hitDocX = -1, hitDocY = -1;
                boolean foundBare = false;
                for (int py = 40; py < chatScreen.height - 56; py += 4) {
                    for (int px = 20; px < chatScreen.width - 20; px += 6) {
                        String u = (String) findLink.invoke(chatScreen, (double) px, (double) py);
                        if ("https://docs.neoforged.net/".equals(u) && hitDocX < 0) { hitDocX = px; hitDocY = py; }
                        if ("https://openai.goldgom.top/v1".equals(u)) foundBare = true;
                    }
                }
                if (hitDocX < 0 || !foundBare) {
                    throw new AssertionError("Clickable Markdown or bare URL was not hit-testable in rendered chat rows");
                }
                chatScreen.mouseClicked(hitDocX, hitDocY, 0);
                if (!(mc.screen instanceof net.minecraft.client.gui.screens.ConfirmLinkScreen confirmScreen)) {
                    throw new AssertionError("Clicking chat link did not open ConfirmLinkScreen: " + mc.screen);
                }
                mc.setScreen(chatScreen);
                // Trigger right-click context menu on the rendered link inside the chat viewport
                var menuField = AgentChatScreen.class.getDeclaredField("contextMenu");
                menuField.setAccessible(true);
                mc.keyboardHandler.setClipboard("");
                if (!chatScreen.mouseClicked(hitDocX, hitDocY, 1) || menuField.get(chatScreen) == null) {
                    throw new AssertionError("Right-click on chat link did not open context copy menu");
                }
            } else if (frame == 220) {
                if (!(mc.screen instanceof AgentChatScreen chatScreen))
                    throw new AssertionError("Expected AgentChatScreen for context menu");
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("chat-context-menu.png").toFile());
                }
                var menuField = AgentChatScreen.class.getDeclaredField("contextMenu");
                menuField.setAccessible(true);
                Object menuObj = menuField.get(chatScreen);
                var mxF = menuObj.getClass().getDeclaredField("x");
                var myF = menuObj.getClass().getDeclaredField("y");
                mxF.setAccessible(true);
                myF.setAccessible(true);
                // Option 0 on a right-clicked link copies the exact link URL!
                chatScreen.mouseClicked(mxF.getInt(menuObj) + 20, myF.getInt(menuObj) + 8, 0);
                if (!"https://docs.neoforged.net/".equals(mc.keyboardHandler.getClipboard())) {
                    throw new AssertionError("Right-click copy link did not copy URL to clipboard: " + mc.keyboardHandler.getClipboard());
                }
                mc.setScreen(new SettingsScreen(chatScreen));
            } else if (frame == 226) {
                if (!(mc.screen instanceof SettingsScreen))
                    throw new AssertionError("SettingsScreen (mod设置) did not open");
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("mod-settings.png").toFile());
                }
                ClientMod.openServerStatus(mc.screen, err -> { throw new AssertionError("openServerStatus failed: " + err); });
            } else if (frame == 238) {
                if (mc.screen == null || !mc.screen.getClass().getSimpleName().equals("StationControlScreen"))
                    throw new AssertionError("StationControlScreen did not open: " + mc.screen);
                var dataField = mc.screen.getClass().getDeclaredField("state");
                dataField.setAccessible(true);
                var stData = (com.google.gson.JsonObject) dataField.get(mc.screen);
                if (stData.get("portable").getAsBoolean() || stData.get("grade").getAsInt() != 3
                        || stData.get("executorCount").getAsInt() < 1 || stData.get("droneCount").getAsInt() != 16
                        || !stData.get("health").getAsString().isEmpty()) {
                    throw new AssertionError("Expected online Grade 3 server linked to AI Execution Unit with 16 drones, got: " + stData);
                }
                if (mc.getResourceManager().getResource(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/ai_robot.png")).isEmpty()) {
                    throw new AssertionError("Robot FakePlayer skin texture ai_robot.png not loaded on client");
                }
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("server-status.png").toFile());
                }
                // Switch directly from Server panel to linked AI Execution Unit panel!
                long execPosLong = stData.get("firstExecutorPos").getAsLong();
                var switchMethod = mc.screen.getClass().getDeclaredMethod("switchTargetPos", long.class);
                switchMethod.setAccessible(true);
                switchMethod.invoke(mc.screen, execPosLong);
            } else if (frame == 243) {
                var dataField = mc.screen.getClass().getDeclaredField("state");
                dataField.setAccessible(true);
                var exData = (com.google.gson.JsonObject) dataField.get(mc.screen);
                if (!"executor".equals(exData.get("unitKind").getAsString()) || exData.get("grade").getAsInt() != 1
                        || exData.get("craftingGrid").getAsInt() != 3 || exData.get("droneCount").getAsInt() != 16) {
                    throw new AssertionError("Expected online AI Execution Unit panel with 3x3 crafting & 16 drones, got: " + exData);
                }
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("executor-status.png").toFile());
                }
                // Equip Creative Portable Terminal and verify standalone server status view
                var srv = mc.getSingleplayerServer();
                if (srv != null) {
                    srv.execute(() -> {
                        var sp = srv.getPlayerList().getPlayers().getFirst();
                        var creativeStack = new net.minecraft.world.item.ItemStack(top.goldgom.aibotassist.StationBlocks.CREATIVE_REMOTE.get());
                        sp.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, creativeStack);
                        creativeStack.use(sp.serverLevel(), sp, net.minecraft.world.InteractionHand.MAIN_HAND);
                    });
                }
            } else if (frame == 248) {
                ClientMod.openServerStatus(null, err -> { throw new AssertionError("Portable openServerStatus failed: " + err); });
            } else if (frame == 256) {
                if (mc.screen == null || !mc.screen.getClass().getSimpleName().equals("StationControlScreen"))
                    throw new AssertionError("Portable StationControlScreen did not open: " + mc.screen);
                var dataField = mc.screen.getClass().getDeclaredField("state");
                dataField.setAccessible(true);
                var portData = (com.google.gson.JsonObject) dataField.get(mc.screen);
                if (!portData.get("portable").getAsBoolean() || !portData.get("infiniteCapacity").getAsBoolean()
                        || portData.get("canNetwork").getAsBoolean()) {
                    throw new AssertionError("Expected standalone Creative Portable Terminal panel, got: " + portData);
                }
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("server-status-portable.png").toFile());
                }
                mc.setScreen(null);
                var srv = mc.getSingleplayerServer();
                if (srv != null) {
                    srv.execute(() -> {
                        var sp = srv.getPlayerList().getPlayers().getFirst();
                        sp.getInventory().clearContent();
                        sp.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();
                        var tBe = sp.serverLevel().getBlockEntity(new net.minecraft.core.BlockPos(40, -60, 34));
                        var eBe = sp.serverLevel().getBlockEntity(new net.minecraft.core.BlockPos(48, -60, 34));
                        if (tBe instanceof top.goldgom.aibotassist.StationEntity tSe) tSe.markWorking(200);
                        if (eBe instanceof top.goldgom.aibotassist.StationEntity eSe) eSe.markWorking(200);
                        sp.connection.teleport(44.5, -56.8, 42.8, 180f, 10f);
                        srv.getCommands().performPrefixedCommand(srv.createCommandSourceStack(), "aibot survival tier 1");
                    });
                }
            } else if (frame == 266) {
                if (ClientMod.showServerStatusUi()) throw new AssertionError("Mode 1 did not hide server status UI");
                try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    image.writeToFile(out.resolve("world-pipes-and-rack.png").toFile());
                }
                Files.writeString(out.resolve("result.txt"),
                    "5 cards + chat cyber UI + right-click copy + mod settings + Grade 3 server & drones + portable server + world pipes verified");
                mc.stop();
            }
            return;
        }
        if(++frame==1 && index==1) {
            posted=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                try {
                    var args=com.google.gson.JsonParser.parseString("""
                        {"item":"minecraft:piston","steps":[{"text":"A piston facing up","blocks":[{"id":"minecraft:piston","x":3,"y":1,"z":3,"facing":"up"}]}]}
                        """).getAsJsonObject();
                    return ClientIntegrations.request("show_ponder",args,()->true);
                }catch(Exception ex){throw new IllegalStateException(ex);}
            });
            jeiVerified=java.util.concurrent.CompletableFuture.runAsync(()->{
                try {
                    var crushed=ClientIntegrations.request("query_jei",com.google.gson.JsonParser.parseString(
                        "{\"item\":\"create:crushed_raw_iron\",\"role\":null,\"category\":null,\"offset\":null,\"limit\":20}").getAsJsonObject(),()->true);
                    if(!"completed".equals(crushed.get("status").getAsString()) || crushed.getAsJsonArray("recipes").isEmpty())
                        throw new AssertionError("query_jei item+oversized limit failed: "+crushed);
                    var cat=ClientIntegrations.request("query_jei",com.google.gson.JsonParser.parseString(
                        "{\"category\":\"create:crushing\",\"limit\":10}").getAsJsonObject(),()->true);
                    if(!"completed".equals(cat.get("status").getAsString()) || cat.getAsJsonArray("recipes").size()!=8 || !cat.get("truncated").getAsBoolean())
                        throw new AssertionError("query_jei category+clamped limit failed: "+cat);
                    var misrouted=ClientIntegrations.request("query_jei",com.google.gson.JsonParser.parseString(
                        "{\"item\":\"create:crushing\"}").getAsJsonObject(),()->true);
                    if(!"rejected".equals(misrouted.get("status").getAsString()) || !misrouted.get("reason").getAsString().contains("category=\"create:crushing\""))
                        throw new AssertionError("query_jei category-in-item hint failed: "+misrouted);
                    var badLimit=ClientIntegrations.request("query_jei",com.google.gson.JsonParser.parseString(
                        "{\"limit\":0}").getAsJsonObject(),()->true);
                    if(!"rejected".equals(badLimit.get("status").getAsString()) || !"limit_must_be_at_least_1".equals(badLimit.get("reason").getAsString()))
                        throw new AssertionError("query_jei InvocationTargetException unwrap failed: "+badLimit);
                    var mb=ClientIntegrations.request("query_jei",com.google.gson.JsonParser.parseString(
                        "{\"category\":\"aibotassist:workstation_multiblock\"}").getAsJsonObject(),()->true);
                    if(!"completed".equals(mb.get("status").getAsString()) || mb.getAsJsonArray("recipes").size()!=4)
                        throw new AssertionError("workstation_multiblock JEI recipes missing: "+mb);
                }catch(Exception ex){throw new IllegalStateException(ex);}
            });
        }
        if(frame==30) {
            var spec=cards.get(index);
            if (index == 0) {
                var ime = PinyinEngine.get();
                if (ime.query("donglichongyaji").candidates().stream().noneMatch(c -> c.text().equals("动力冲压机"))
                    || ime.query("fjc").candidates().stream().noneMatch(c -> c.text().equals("富集仓"))) {
                    throw new AssertionError("Missing Create or Mekanism block in the built-in IME");
                }
            }
            if(index==2){
                var pages=new GuideRecipes().pages(spec.item(),"");
                if(pages.stream().noneMatch(p->p.title().startsWith("JEI") || p.title().startsWith("EMI")))throw new AssertionError("Viewer did not supply a native recipe layout");
            }
            if (index==1) {
                if (!posted.isDone() || !posted.join().get("posted_to_chat").getAsBoolean())throw new AssertionError("Live scene was not published");
                if (jeiVerified == null) throw new AssertionError("JEI smoke was not scheduled");
                jeiVerified.join();
                var message=ClientMod.chat.messages().getLast();
                var generated=ChatCards.parse(message.text()).getFirst();
                if (!(generated instanceof GuideSpec generatedSpec))throw new AssertionError("No playable live card");
                spec=generatedSpec;
            }
            mc.setScreen(new AgentChatScreen(spec));
        }
        if(index==3 && frame==90){
            var spec=cards.get(index);
            var book=new GuideRecipes();
            var sheet=book.routes("create:iron_sheet").stream().filter(r->r.process().equals("create:pressing")).findFirst().orElseThrow();
            var clay=book.routes("minecraft:clay_ball").stream().filter(r->r.id().equals("mekanism:enriching/clay_ball")).findFirst().orElseThrow();
            if(sheet.inputs().getOrDefault("minecraft:iron_ingot",0L)!=1 || clay.yield()!=4 || clay.inputs().getOrDefault("minecraft:clay",0L)!=1)
                throw new AssertionError("Machine recipe counts were not decoded");
            var costs=book.calculate(spec,"").materials();
            if(costs.getOrDefault("minecraft:cobblestone",0L)!=32 || costs.getOrDefault("minecraft:redstone",0L)!=8
                || costs.getOrDefault("minecraft:raw_iron",0L)!=8)
                throw new AssertionError("Unexpected batch ingredients: "+costs);
        }
        if(frame<110)return;
        if(!(mc.screen instanceof AgentChatScreen chat))throw new AssertionError("Chat child window was lost");
        var guide=AgentChatScreen.class.getDeclaredField("guide");guide.setAccessible(true);
        Object panel=guide.get(chat);
        var error=panel.getClass().getDeclaredField("error");error.setAccessible(true);
        if(!"".equals(error.get(panel)))throw new AssertionError("Guide failure: "+error.get(panel));
        if(index<2){
            var scene=panel.getClass().getDeclaredField("scene");scene.setAccessible(true);
            if(!(scene.get(panel) instanceof GuideScene nativeScene) || nativeScene.time()<=0)throw new AssertionError("Native scene did not play");
            if(index==0 && frame==110){
                var tab=top.goldgom.aibotassist.StationBlocks.MACHINES_TAB.get();
                if(tab==null || !tab.getIconItem().is(top.goldgom.aibotassist.StationBlocks.TERMINAL.get().asItem()))
                    throw new AssertionError("Dedicated machines creative tab missing on client");
                // Seek to step 6 so the full 3x3x3 cluster + wireless spire is visible in screenshot 0.png
                nativeScene.seek(5 * 80 + 45);
                return;
            }
        }
        if(index==0 && frame<114)return;
        Path out=Path.of("guide-smoke"); Files.createDirectories(out);
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(out.resolve((index==3 && frame>110?"materials":Integer.toString(index))+".png").toFile());}
        if(index==3 && frame==110){
            int left=Math.max(10,(chat.width-528)/2);
            chat.mouseClicked(left+155,18+30,0);
            return;
        }
        if(index==3 && frame<114)return;
        mc.setScreen(null);frame=0;
        if(++index==cards.size()){
            // Verify multi-session sidebar & Mode 3 server status screen on real integrated client/server
            if (index == cards.size()) {
                    var srv = mc.getSingleplayerServer();
                if (srv != null) {
                    srv.execute(() -> {
                        var sp = srv.getPlayerList().getPlayers().getFirst();
                        var termPos = new net.minecraft.core.BlockPos(40, -60, 34);
                        var execPos = new net.minecraft.core.BlockPos(48, -60, 34);
                        for (int dx = -6; dx <= 14; dx++) for (int dy = 0; dy <= 7; dy++) for (int dz = -7; dz <= 6; dz++) {
                            sp.serverLevel().removeBlock(termPos.offset(dx, dy, dz), false);
                        }
                        top.goldgom.aibotassist.StationEntity.placeStructure(sp.serverLevel(), termPos, net.minecraft.core.Direction.SOUTH, 3, true);
                        top.goldgom.aibotassist.StationEntity.placeExecutionUnit(sp.serverLevel(), execPos, net.minecraft.core.Direction.SOUTH, true);
                        var rack = (top.goldgom.aibotassist.StationEntity) sp.serverLevel().getBlockEntity(termPos);
                        var exec = (top.goldgom.aibotassist.StationEntity) sp.serverLevel().getBlockEntity(execPos);
                        var tools = java.util.List.of(
                            net.minecraft.world.item.Items.IRON_PICKAXE,
                            net.minecraft.world.item.Items.IRON_AXE,
                            net.minecraft.world.item.Items.IRON_SHOVEL,
                            net.minecraft.world.item.Items.IRON_HOE,
                            net.minecraft.world.item.Items.IRON_SWORD
                        );
                        var chip = new net.minecraft.world.item.ItemStack(top.goldgom.aibotassist.StationChip.ORCHESTRATION.item());
                        for (int slot = 0; slot < rack.getContainerSize(); slot++) {
                            if (rack.canPlaceItem(slot, chip)) { rack.setItem(slot, chip); break; }
                        }

                        for (int ti = 0; ti < tools.size(); ti++) {
                            exec.setItem(ti + 1, new net.minecraft.world.item.ItemStack(tools.get(ti)));
                        }
                        exec.installCraftingModule(new net.minecraft.world.item.ItemStack(top.goldgom.aibotassist.StationBlocks.CRAFTING_MODULE.get()));
                        exec.executorDroneBays().getFirst().setItem(0, new net.minecraft.world.item.ItemStack(top.goldgom.aibotassist.StationBlocks.DRONE.get(), 16));
                        var execPPos = top.goldgom.aibotassist.StationEntity.executorPowerPos(execPos, net.minecraft.core.Direction.SOUTH);
                        ((top.goldgom.aibotassist.StationEntity) sp.serverLevel().getBlockEntity(execPPos)).insert(48000);

                        var pPos = top.goldgom.aibotassist.StationEntity.powerPos(termPos, net.minecraft.core.Direction.SOUTH);
                        var cPos = top.goldgom.aibotassist.StationEntity.coolantPos(termPos, net.minecraft.core.Direction.SOUTH);
                        ((top.goldgom.aibotassist.StationEntity) sp.serverLevel().getBlockEntity(pPos)).insert(52000);
                        ((top.goldgom.aibotassist.StationEntity) sp.serverLevel().getBlockEntity(cPos)).changeFluid(false, 6 * top.goldgom.aibotassist.StationEntity.BUCKET);
                        // Place 6-way connected data cable & fluid pipe elbows outside the east wing (side=+3 -> east(3))
                        var ifacePos = top.goldgom.aibotassist.StationEntity.offset(termPos, net.minecraft.core.Direction.SOUTH, 3, 0, 3);
                        sp.serverLevel().setBlockAndUpdate(ifacePos, top.goldgom.aibotassist.StationBlocks.INTERFACE.get().defaultBlockState());
                        sp.serverLevel().setBlockAndUpdate(ifacePos.east(), top.goldgom.aibotassist.StationBlocks.DATA_PIPE.get().defaultBlockState());
                        sp.serverLevel().setBlockAndUpdate(ifacePos.east().south(), top.goldgom.aibotassist.StationBlocks.DATA_PIPE.get().defaultBlockState());
                        var wingCoolPos = top.goldgom.aibotassist.StationEntity.offset(termPos, net.minecraft.core.Direction.SOUTH, 3, 1, 2);
                        sp.serverLevel().setBlockAndUpdate(wingCoolPos, top.goldgom.aibotassist.StationBlocks.COOLANT.get().defaultBlockState());
                        var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
                        sp.serverLevel().setBlockAndUpdate(wingCoolPos.east(), top.goldgom.aibotassist.StationBlocks.PIPE.get().defaultBlockState().setValue(facing, net.minecraft.core.Direction.WEST));
                        sp.serverLevel().setBlockAndUpdate(wingCoolPos.east().south(), top.goldgom.aibotassist.StationBlocks.PIPE.get().defaultBlockState().setValue(facing, net.minecraft.core.Direction.NORTH));
                        sp.connection.teleport(40.5, -60.0, 36.5, 180f, 0f);
                        srv.getCommands().performPrefixedCommand(srv.createCommandSourceStack(), "aibot survival tier 3");
                    });
                }
                if (ClientSessions.ready()) {
                    ClientSessions.renameSession(ClientSessions.activeSessionId(), "机械动力洗矿产线");
                    ClientSessions.createSession("Mek核电站规划");
                }
                mc.setScreen(new AgentChatScreen());
                frame = 200;
                return;
            }
        }
    }
}

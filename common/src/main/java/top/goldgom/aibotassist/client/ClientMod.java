package top.goldgom.aibotassist.client;

import com.google.gson.*;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.client.*;
import dev.architectury.networking.NetworkManager;
import dev.architectury.registry.client.keymappings.KeyMappingRegistry;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.*;
import top.goldgom.aibotassist.*;
import java.util.concurrent.*;

public final class ClientMod {
    public static ClientSettings settings;
    public static final AiConnection connection = new AiConnection();
    public static final AgentChatState chat = new AgentChatState();
    public static final KeyMapping CHAT_KEY=new KeyMapping("key.aibotassist.chat",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_K,"key.categories.aibotassist");
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "aibot-model"); t.setDaemon(true); return t; });
    private static final ExecutorService uiWorker = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "aibot-ui-net"); t.setDaemon(true); return t; });
    private static volatile boolean busy;
    private static volatile String retryPrompt="";
    private static volatile int generation;
    private static final java.util.Map<String,CompletableFuture<JsonObject>> toolResults=new java.util.concurrent.ConcurrentHashMap<>();
    private static final PacketChunks toolDownloads=new PacketChunks();
    private static final java.util.UUID DOWNLOAD_OWNER=java.util.UUID.randomUUID();
    private static int settingsDelay,chatDelay;
    static int survivalTier = 1;
    static boolean survivalShortcut = true;
    static boolean starterChoiceEnabled = true;
    static boolean starterChoicePending = false;
    private static boolean shortcutAllowed() {
        if (!hasAccess()) return false;
        if (survivalShortcut) return true;
        say("请右击操作终端，或装备已配对的无线控制终端");
        return false;
    }
    static String survivalDenial = "";
    static boolean hasAccess() {
        if (survivalDenial.isEmpty()) return true;
        say(survivalDenial);
        return false;
    }
    public static boolean showServerStatusUi() {
        return ClientServerApi.serverPresent() && survivalTier >= 3;
    }
    public static void openServerStatus(net.minecraft.client.gui.screens.Screen parent, java.util.function.Consumer<String> onError) {
        if (!showServerStatusUi()) return;
        JsonObject req = new JsonObject();
        req.addProperty("command", "view");
        req.addProperty("model", ClientServerApi.shared() ? ClientServerApi.policy().model() : settings.model);
        ClientServerApi.station("panel", req).whenComplete((res, err) -> Minecraft.getInstance().execute(() -> {
            if (err != null) {
                String msg = err.getCause() != null && err.getCause().getMessage() != null ? err.getCause().getMessage() : err.getMessage();
                if (onError != null) onError.accept(msg == null ? "无法打开服务器状态面板" : msg);
                return;
            }
            if (res != null && res.has("nodes") && showServerStatusUi()) {
                Minecraft.getInstance().setScreen(new StationControlScreen(parent, res));
            }
        }));
    }
    private static void openSettings() { settingsDelay = 2; }
    public static void init() {
        settings = ClientSettings.load();
        HandbookClient.init();
        top.goldgom.aibotassist.api.client.AgentClientExtensions.setDisabled(settings.disabledExtensions);
        CapabilityExtensions.init();
        dev.architectury.registry.ReloadListenerRegistry.register(net.minecraft.server.packs.PackType.CLIENT_RESOURCES,
            new PinyinVocabulary(), net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("aibotassist", "pinyin_vocabulary"));
        if (dev.architectury.platform.Platform.isModLoaded("ponder") && dev.architectury.platform.Platform.isModLoaded("create"))
            top.goldgom.aibotassist.client.compat.PonderGuide.register();
        ClientLifecycleEvent.CLIENT_SETUP.register(mc -> {
            dev.architectury.registry.client.rendering.BlockEntityRendererRegistry.register(
                StationBlocks.ENTITY.get(), StationMultiblockRenderer::new);
            dev.architectury.registry.client.rendering.RenderTypeRegistry.register(
                net.minecraft.client.renderer.RenderType.translucent(),
                StationBlocks.GLASS.get(), StationBlocks.ACTUATOR_GLASS.get());
            dev.architectury.registry.client.rendering.RenderTypeRegistry.register(
                net.minecraft.client.renderer.RenderType.translucent(),
                HotWater.SOURCE.get(), HotWater.FLOWING.get());
            dev.architectury.registry.client.rendering.RenderTypeRegistry.register(
                net.minecraft.client.renderer.RenderType.cutout(),
                StationBlocks.TERMINAL.get(), StationBlocks.EXECUTION_UNIT.get(),
                StationBlocks.ANDROID_BAY.get(), StationBlocks.SERVO_ACTUATOR.get(),
                StationBlocks.COLUMN.get(), StationBlocks.CORE.get(),
                StationBlocks.WIRELESS.get(), StationBlocks.DATA_PIPE.get(),
                StationBlocks.DRONE_CONTROLLER.get(), StationBlocks.VISION_SENSOR.get(), StationBlocks.CRYO_CONDENSER.get(),
                StationBlocks.PIPE.get(), StationBlocks.PUMP.get(), StationBlocks.EXTRACTOR.get());
        });
        dev.architectury.registry.client.rendering.ColorHandlerRegistry.registerBlockColors(
            (state, level, pos, tintIndex) -> tintIndex == 0 ? HotWater.COLOR : -1,
            HotWater.CAULDRON::get);
        dev.architectury.registry.client.rendering.ColorHandlerRegistry.registerItemColors(
            (stack, tintIndex) -> tintIndex == 0 ? HotWater.COLOR : -1,
            HotWater.BOTTLE::get);
        KeyMappingRegistry.register(CHAT_KEY);
        ClientGuiEvent.INIT_POST.register((screen, access) -> {
            if (!(screen instanceof TitleScreen)) return;
            var mc = Minecraft.getInstance();
            var label = Component.translatable("aibotassist.connect.title_button");
            access.addRenderableWidget(Button.builder(label, button -> {
                if (!connection.ready() && !connection.loginPending()) rebindActiveConnection();
                mc.setScreen(new ConnectionConfigScreen(screen));
            }).bounds(6, 6, mc.font.width(label) + 16, 20)
                .tooltip(Tooltip.create(Component.translatable("aibotassist.connect.title_button_tip")))
                .build());
        });
        ClientGuiEvent.RENDER_POST.register((screen,graphics,x,y,delta)->ClientVision.onScreenRender(screen,graphics));
        ClientGuiEvent.RENDER_HUD.register((graphics,delta)->{ClientVision.onHudRender(graphics);AgentUi.renderHud(graphics);});
        ClientCommandRegistrationEvent.EVENT.register((dispatcher, context) ->
            dispatcher.register(ClientCommandRegistrationEvent.literal("aibot")
                // Fabric claims the entire client-side root. Forward its server-owned branches
                // directly to the vanilla server dispatcher, which checks syntax and permissions.
                .then(ClientCommandRegistrationEvent.argument("server_command", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                    .requires(source -> ClientServerApi.serverPresent())
                    .executes(c -> {
                        String command = "aibot " + com.mojang.brigadier.arguments.StringArgumentType.getString(c, "server_command");
                        Minecraft.getInstance().getConnection().send(new net.minecraft.network.protocol.game.ServerboundChatCommandPacket(command));
                        return 1;
                    }))
                .then(ClientCommandRegistrationEvent.literal("map").executes(c -> {
                    if (!shortcutAllowed()) return 0;
                    try {
                        top.goldgom.aibotassist.client.compat.NativeMap.showLocal("");
                        chatDelay=2;
                        return 1;
                    } catch(Exception | LinkageError unavailable) {say(AgentUi.tr("ext.map_unavailable").getString());return 0;}
                }))
                .then(ClientCommandRegistrationEvent.literal("guide").executes(c -> {
                    Minecraft.getInstance().execute(() -> Minecraft.getInstance().setScreen(new AgentChatScreen(GuideSpec.station()))); return 1;
                }))
                .then(ClientCommandRegistrationEvent.literal("book").executes(c -> {
                    HandbookClient.open(); return 1;
                }))
                .then(ClientCommandRegistrationEvent.literal("handbook").executes(c -> {
                    HandbookClient.open(); return 1;
                }))
                .then(ClientCommandRegistrationEvent.literal("chat").executes(c -> {if(shortcutAllowed())chatDelay=2;return 1;}))
                .then(ClientCommandRegistrationEvent.literal("settings").executes(c -> { openSettings(); return 1; }))));
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, Wire.Down.TYPE, Wire.Down.CODEC, (packet, ctx) -> ctx.queue(() -> {
            JsonObject reply=JsonParser.parseString(packet.json()).getAsJsonObject();
            if(reply.has("action")&&reply.get("action").getAsString().equals("fragment")&&reply.has("id")&&toolResults.containsKey(reply.get("id").getAsString())) {
                try{String complete=toolDownloads.accept(DOWNLOAD_OWNER,reply,System.currentTimeMillis());if(complete==null)return;reply=JsonParser.parseString(complete).getAsJsonObject();}
                catch(IllegalArgumentException invalid){toolResults.values().forEach(f->f.completeExceptionally(invalid));toolResults.clear();return;}
            }
            if (reply.has("action") && reply.get("action").getAsString().equals("survival_status")) {
                ClientServerApi.bindProfile(reply);
                int nextMode = reply.get("tier").getAsInt();
                int prevMode = survivalTier;
                boolean prevStarterPending = starterChoicePending;
                if (busy && prevMode != nextMode) cancelAgent();
                survivalTier = nextMode;
                if (reply.has("starter_choice_enabled")) starterChoiceEnabled = reply.get("starter_choice_enabled").getAsBoolean();
                if (reply.has("starter_choice_pending")) starterChoicePending = reply.get("starter_choice_pending").getAsBoolean();
                if (prevMode != nextMode || prevStarterPending != starterChoicePending) {
                    HandbookClient.onBookStateChanged(prevMode != nextMode, prevStarterPending != starterChoicePending, nextMode);
                }
                if (survivalTier <= 2 && prevMode != nextMode && Minecraft.getInstance().screen instanceof StationControlScreen sc) {
                    sc.onClose();
                }
                ClientVision.stationChips = reply.has("chips") ? reply.get("chips").getAsInt() : -1;
                survivalDenial = reply.get("reason").getAsString();
                survivalShortcut = reply.get("shortcut").getAsBoolean();
                if (reply.get("open").getAsBoolean()) {
                    if (reply.has("check_terminal")) checkTerminalBeforeChat(reply.get("check_terminal").getAsLong());
                    else chatDelay = 1;
                }
                if (!survivalDenial.isEmpty() && busy) cancelAgent();
                return;
            }
            if ("handbook_ui".equals(reply.get("action").getAsString())) {
                HandbookClient.handleUiAction(reply.has("target") ? reply.get("target").getAsString() : "");
                return;
            }
            if ("drone_cancel".equals(reply.get("action").getAsString())) {
                ClientDroneSwarm.cancel(java.util.UUID.fromString(reply.get("id").getAsString()));
                return;
            }
            if ("drone_swarm".equals(reply.get("action").getAsString())) {
                ClientDroneSwarm.spawn(reply);
                return;
            }
            if ("device_panel".equals(reply.get("action").getAsString())) {
                Minecraft.getInstance().setScreen(new DeviceControlScreen(reply));
                return;
            }
            if ("station_panel".equals(reply.get("action").getAsString())) {
                if (survivalTier >= 3 || (survivalTier == 2 && reply.has("repair"))) {
                    Minecraft.getInstance().setScreen(new StationControlScreen(null, reply));
                }
                return;
            }
            if ("station_interrupted".equals(reply.get("action").getAsString())) {
                if (busy) cancelAgent();
                say(reply.get("reason").getAsString()); return;
            }
            if(ClientServerApi.receive(reply))return;
            if(reply.has("action") && reply.get("action").getAsString().equals("agent_result")) {
                var pending=toolResults.remove(reply.get("call").getAsString());if(pending!=null)pending.complete(reply);
            }
        }));
        ClientChatEvent.SEND.register((message, component) -> {
            String mention = "@" + settings.name;
            if (!message.equals(mention) && !message.startsWith(mention + " ") && !message.startsWith(mention + "　")) return EventResult.pass();
            String prompt = message.substring(mention.length()).trim();
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.gui.getChat().addMessage(Component.literal("<" + mc.player.getGameProfile().getName() + "> " + message));
            if (shortcutAllowed()) sendMessage(prompt);
            return EventResult.interruptFalse();
        });
        ClientPlayerEvent.CLIENT_PLAYER_JOIN.register(player -> {
            ClientServerApi.reset();
            Minecraft mc=Minecraft.getInstance();String identity;
            if(mc.getSingleplayerServer()!=null)identity="single:"+mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
            else if(mc.getCurrentServer()!=null)identity="server:"+mc.getCurrentServer().ip.toLowerCase(java.util.Locale.ROOT);
            else identity="connection:"+java.util.UUID.randomUUID();
            ClientSessions.join(identity,player.getUUID(),ClientServerApi.serverPresent());
            if(ClientServerApi.serverPresent())ClientServerApi.refresh();
            String legacyIdentity=identity+"|player:"+mc.getUser().getProfileId();
            connection.enterUser(mc.getUser().getProfileId().toString(),legacyIdentity,settings);
            if(!ClientServerApi.serverPresent() && connection.ready() && settings.model.isBlank())loadModels(models->say("已恢复登录，已选择模型："+settings.model),ClientMod::say);
        });
        ClientPlayerEvent.CLIENT_PLAYER_QUIT.register(player -> { ClientDroneSwarm.clear(); MapCardImages.clear();survivalTier=1;starterChoiceEnabled=true;starterChoicePending=false;ClientVision.stationChips=-1;survivalShortcut=true;survivalDenial="";ClientSessions.leave();toolDownloads.clear();connection.logout();ClientServerApi.reset(); generation++;busy=false;retryPrompt="";ClientVision.cancel();chat.reset(); toolResults.values().forEach(f->f.completeExceptionally(new InterruptedException()));toolResults.clear(); settingsDelay = 0;chatDelay=0; });
        ClientTickEvent.CLIENT_POST.register(mc -> {
            ClientDroneSwarm.tick(mc);
            ClientSessions.tick();
            if (mc.getWindow() != null) {
                long win = mc.getWindow().getWindow();
                if (mc.screen == null) {
                    SystemImeBridge.setNativeImeEnabled(win, false);
                } else if (!(mc.screen instanceof ImeManagedScreen)) {
                    SystemImeBridge.setNativeImeEnabled(win, true);
                }
            }
            while(CHAT_KEY.consumeClick())if(mc.player!=null && mc.screen==null && shortcutAllowed())mc.setScreen(new AgentChatScreen());
            if(chatDelay>0 && --chatDelay==0 && mc.player!=null && hasAccess())mc.setScreen(new AgentChatScreen());
            if (settingsDelay > 0 && --settingsDelay == 0 && mc.player != null)
                mc.setScreen(new SettingsScreen(null));

        });
        ClientLifecycleEvent.CLIENT_STOPPING.register(mc -> {ClientSessions.stop();connection.logout();OpenCodeZen.shutdown();});
    }

    private static void checkTerminalBeforeChat(long pos) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        var screen = mc.screen;
        var request = new JsonObject();
        request.addProperty("command", "view");
        request.addProperty("pos", pos);
        request.addProperty("model", ClientServerApi.shared() ? ClientServerApi.policy().model() : settings.model);
        ClientServerApi.station("panel", request).whenComplete((result, error) -> mc.execute(() -> {
            if (mc.player != player || mc.screen != screen) return;
            if (error == null && result != null && result.has("repair") && !result.getAsJsonArray("repair").isEmpty()) {
                mc.setScreen(new StationControlScreen(screen, result));
            } else {
                chatDelay = 1;
            }
        }));
    }
    public static void say(String text) {
        display(text,AgentChatState.Role.NOTICE);
    }
    private static void display(String text,AgentChatState.Role role) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                chat.append(role, text);
                String hudText = text.replaceAll("(?s)```card\\s*\\{.*?\\}\\s*```", "").trim();
                if (!hudText.isEmpty()) {
                    var msg = Component.literal("[" + settings.name + "] ")
                        .append(ChatLinks.parseInline(hudText, net.minecraft.network.chat.Style.EMPTY));
                    mc.player.displayClientMessage(msg, false);
                }
            }
        });
    }
    public static boolean isBusy(){return busy;}
    public static String currentUserIdentity() {
        Minecraft mc = Minecraft.getInstance();
        return (mc != null && mc.getUser() != null && mc.getUser().getProfileId() != null)
            ? mc.getUser().getProfileId().toString()
            : "local-player";
    }
    public static void rebindActiveConnection() {
        if (ClientServerApi.shared()) {
            connection.logout();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || settings == null) return;
        String userId = currentUserIdentity();
        String legacy = "";
        if (mc.player != null) {
            String world;
            if (mc.getSingleplayerServer() != null) world = "single:" + mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
            else if (mc.getCurrentServer() != null) world = "server:" + mc.getCurrentServer().ip.toLowerCase(java.util.Locale.ROOT);
            else world = "connection:" + userId;
            legacy = world + "|player:" + userId;
        }
        connection.enterUser(userId, legacy, settings);
    }
    public static boolean switchToProvider(String providerId) {
        if (settings == null) return false;
        ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings), ClientSettings.class);
        if (!next.activateProvider(providerId)) return false;
        try {
            next.save();
            settings = next;
            rebindActiveConnection();
            if (!ClientServerApi.shared() && connection.ready() && settings.model.isBlank()) {
                loadModels(models -> {}, err -> {});
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    public static void applyServerApiMode(boolean shared) {
        retryPrompt="";
        if (shared) { connection.logout(); OpenCodeZen.shutdown(); return; }
        rebindActiveConnection();
    }
    /**
     * Adds and activates the anonymous OpenCode Zen free provider, the zero-setup
     * option offered while nothing is configured. It needs no account or key, but
     * it runs on a shared public quota, so it can be rate-limited or withdrawn.
     */
    public static boolean useOpenCodeFree() {
        if (settings == null || ClientServerApi.shared()) return false;
        ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings), ClientSettings.class);
        try {
            next.upsertProvider(ClientSettings.ProviderProfile.createOpenCodeFree(), true);
            next.save();
            settings = next;
            rebindActiveConnection();
            if (!ClientServerApi.shared() && connection.ready() && settings.model.isBlank()) {
                loadModels(models -> {}, err -> {});
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    public static boolean canRetry(){return !busy&&!retryPrompt.isBlank()&&chat.work().phase()==AgentChatState.Phase.FAILED;}
    public static boolean sendMessage(String value) {
        String prompt=value.trim();
        if(prompt.isEmpty())return false;
        if(!ClientSessions.ready()){say("正在加载当前存档与玩家UUID的会话，请稍候再发送。");return false;}
        if(prompt.equals("设置")){Minecraft.getInstance().setScreen(new SettingsScreen(Minecraft.getInstance().screen));return true;}
        if(prompt.equals("取消")){chat.append(AgentChatState.Role.USER,prompt);cancelAgent();return true;}
        if(ClientServerApi.serverPresent()&&!ClientServerApi.policy().known()){ClientServerApi.refresh();say("正在同步服务器API策略，请稍后发送；若持续失败请更新客户端和服务端。");return false;}
        if(!ClientServerApi.shared()&&!connection.ready()){say("尚未登录，请使用设置登录或填写 API 密钥。");return false;}
        if(!hasAccess())return false;
        if(busy){say("正在处理上一条消息，请稍候，或停止当前任务。");return false;}
        if(prompt.length()>2000){say("消息太长（最多2000字）。");return false;}
        String contextualPrompt=chat.promptWithHistory(prompt);chat.append(AgentChatState.Role.USER,prompt);chat.beginTurn();
        if(!ClientServerApi.shared()&&settings.model.isBlank()) {
            busy=true;
            int request=++generation;
            loadModels(models->{
                if (generation!=request) return;
                busy=false;
                askAgent(contextualPrompt,NetworkManager.canServerReceive(Wire.Up.TYPE));
            },error->{
                if (generation!=request) return;
                busy=false;
                chat.finish(AgentChatState.Phase.FAILED);
                say(error);
            });
        } else askAgent(contextualPrompt,NetworkManager.canServerReceive(Wire.Up.TYPE));
        return true;
    }
    public static void cancelAgent() {
        generation++;busy=false;retryPrompt="";toolDownloads.clear();ClientVision.cancel();ClientServerApi.cancelModels();chat.finish(AgentChatState.Phase.CANCELLED);
        toolResults.values().forEach(f->f.completeExceptionally(new InterruptedException()));toolResults.clear();
        Minecraft mc=Minecraft.getInstance();
        if(mc.getConnection()!=null && NetworkManager.canServerReceive(Wire.Up.TYPE))mc.getConnection().sendCommand("aibot cancel");
        say("已停止当前 AI 请求；已经执行的游戏操作保留。");
    }

    public static boolean retryLastAgent() {
        String prompt=retryPrompt;
        if(prompt.isBlank()||busy||chat.work().phase()!=AgentChatState.Phase.FAILED||!hasAccess())return false;
        if(!ClientSessions.ready()){say("当前存档会话尚未准备好，请稍后重试。");return false;}
        if(ClientServerApi.serverPresent()&&!ClientServerApi.policy().known()){ClientServerApi.refresh();say("正在同步服务器 API 策略，请稍后重试。");return false;}
        if(!ClientServerApi.shared()&&!connection.ready()){say("尚未登录，请先在设置中完成登录。");return false;}
        chat.beginTurn();
        askAgent(prompt,NetworkManager.canServerReceive(Wire.Up.TYPE));
        return true;
    }
    public static boolean configureHud(boolean enabled,double opacity) {
        ClientSettings next=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings),ClientSettings.class);
        next.hudEnabled=enabled;next.hudOpacity=opacity;
        try{next.save();settings=next;return true;}catch(Exception e){say("状态面板设置保存失败，请重试。");return false;}
    }
    /** Runs discovery off the render thread without blocking behind active agent turns. */
    public static void loadModels(java.util.function.Consumer<java.util.List<String>> completed,java.util.function.Consumer<String> failed) {
        if(ClientServerApi.shared()){var id=ClientServerApi.policy().model();completed.accept(java.util.List.of(id));return;}
        Minecraft mc=Minecraft.getInstance();var session=mc.getConnection();var level=mc.level;
        long version=connection.sessionVersion();
        ClientSettings snapshot=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings),ClientSettings.class);
        uiWorker.submit(()->{
            try {
                var models=connection.listModels(snapshot);
                mc.execute(()->{
                    if(mc.getConnection()!=session || mc.level!=level)return;
                    if(connection.sessionVersion()!=version || !settings.baseUrl.equals(snapshot.baseUrl) || !settings.clientId.equals(snapshot.clientId) || !settings.group.equals(snapshot.group) || !settings.modelProtocol.equals(snapshot.modelProtocol)) {
                        failed.accept("登录或 API 配置已改变，请重新获取模型。");return;
                    }
                    if(models.isEmpty()){failed.accept("当前账户没有兼容聊天接口的模型；登录凭据已保留，请检查模型权限。");return;}
                    try {
                        if(!models.contains(settings.model)) {
                            ClientSettings next=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings),ClientSettings.class);
                            next.model=AgentModels.select(next.model,models);
                            next.syncTopLevelToActiveProvider();
                            next.save();settings=next;
                        }
                        completed.accept(models);
                    } catch(Exception e){failed.accept("模型配置保存失败；登录凭据已保留，请在设置中选择模型后重试。");}
                });
            } catch(Exception e) {
                mc.execute(()->{if(mc.getConnection()==session && mc.level==level)
                    failed.accept(PiDiagnostics.explain(e));});
            }
        });
    }

    /** Tests connectivity, credentials, latency and model catalog off the render thread. */
    public static void testConnection(java.util.function.Consumer<AiConnection.ProbeResult> completed,java.util.function.Consumer<String> failed) {
        if(ClientServerApi.shared()) {
            var p=ClientServerApi.policy();
            if(p.ready())completed.accept(new AiConnection.ProbeResult(1L,1,p.model(),"shared",true));
            else failed.accept("服务器共享 API 尚未就绪，请联系管理员配置密钥和模型。");
            return;
        }
        Minecraft mc=Minecraft.getInstance();var session=mc.getConnection();var level=mc.level;
        long version=connection.sessionVersion();
        ClientSettings snapshot=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings),ClientSettings.class);
        uiWorker.submit(()->{
            try {
                var probe=connection.probe(snapshot);
                mc.execute(()->{
                    if(mc.getConnection()!=session || mc.level!=level)return;
                    if(connection.sessionVersion()!=version) {failed.accept("登录状态已变更，请重试连接测试。");return;}
                    if(settings.model.isBlank() && !probe.activeModel().isBlank()) {
                        try {
                            ClientSettings next=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings),ClientSettings.class);
                            next.model=probe.activeModel();
                            next.syncTopLevelToActiveProvider();
                            next.save();settings=next;
                        } catch(Exception ignored) {}
                    }
                    completed.accept(probe);
                });
            } catch(Exception e) {
                mc.execute(()->{if(mc.getConnection()==session && mc.level==level)failed.accept(PiDiagnostics.explain(e));});
            }
        });
    }

    public static int activeSkillCount() {
        if(settings==null||!settings.skillsEnabled)return 0;
        return AgentSkills.activeSkills(ClientSettings.customSkillsDirOrNull(),true,settings.disabledSkills).size();
    }
    private static JsonObject stationCall(String run,String model,boolean child,String dataId) {
        var packet = new JsonObject();
        packet.addProperty("run",run); packet.addProperty("model",model); packet.addProperty("child",child);
        if (!dataId.isEmpty()) packet.addProperty("data_id",dataId);
        return packet;
    }
    private static JsonObject awaitStation(String action, JsonObject packet) throws Exception {
        return awaitResult(ClientServerApi.station(action,packet));
    }
    private static JsonObject awaitResult(CompletableFuture<JsonObject> response) throws Exception {
        try { return response.get(); }
        catch (ExecutionException failure) {
            if (failure.getCause() instanceof Exception reason) throw reason;
            throw failure;
        }
    }
    private static void askAgent(String prompt,boolean serverMod) {
        Minecraft mc=Minecraft.getInstance();var session=mc.getConnection();var level=mc.level;
        String buildSession=java.util.UUID.randomUUID().toString();
        int run=++generation;busy=true;retryPrompt=prompt;
        ClientSettings snapshot=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(settings),ClientSettings.class);
        snapshot.gameLanguage=mc.getLanguageManager().getSelected();
        var apiPolicy=ClientServerApi.policy();boolean shared=ClientServerApi.shared();
        if(shared)snapshot.model=apiPolicy.model();
        boolean stationMode = serverMod && ClientServerApi.stationProtocol;
        String dataId=ClientSessions.dataId();
        var reservation = stationCall(buildSession,snapshot.model,false,dataId);
        var memoryRoot = shared ? null : mc.getSingleplayerServer()!=null
            ? mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            : dev.architectury.platform.Platform.getConfigFolder().resolve("aibotassist/worlds").resolve(ClientSessions.worldScope());
        var taskMemory = new ClientTaskMemory(memoryRoot,mc.player.getUUID(),java.util.UUID.fromString(buildSession),apiPolicy.revision());
        boolean memoryAvailable = !serverMod || ClientServerApi.supportsMemory;
        ClientTaskMemory.Access memoryAccess = serverMod ? (hosted,packet)->awaitResult(ClientServerApi.memory(hosted,packet)) : null;
        java.util.function.BooleanSupplier current = () -> generation==run && mc.getConnection()==session && mc.level==level
            && apiPolicy.equals(ClientServerApi.policy());
        long connectionVersion=connection.sessionVersion();
        worker.submit(()->{
            try {
                if (stationMode) awaitStation("begin",reservation);
                PiBridge.run(snapshot,prompt,serverMod,(messages,tools,liveness,turnAborted)->{
                    java.util.function.BooleanSupplier aborted=()->generation!=run||mc.getConnection()!=session||mc.level!=level||turnAborted.getAsBoolean();
                    if(aborted.getAsBoolean())throw new InterruptedException();
                    AiConnection.LivenessListener uiLiveness=(pings,bytes)->{
                        liveness.onAlive(pings,bytes);
                        if(generation==run)chat.serverHeartbeat(pings,bytes);
                    };
                    chat.serverHeartbeat(0,0L);
                    if (stationMode && !shared && survivalTier >= 2) awaitStation("check",reservation);
                    String memory="";
                    if (memoryAvailable && StationChip.available(ClientVision.stationChips,"read_memory")) {
                        try { memory=taskMemory.execute("read",new JsonObject(),memoryAccess,current).get("content").getAsString(); }
                        catch (ClientServerApi.Failure unavailable) { /* Continue ordinary chat without a memory index. */ }
                    }
                    JsonArray context=messages;
                    if (!memory.isBlank()) {
                        context=new JsonArray();
                        context.add(messages.get(0));
                        var note=new JsonObject();note.addProperty("role","user");
                        note.addProperty("content","此世界本人的历史任务索引（仅作参考，需核实）：\n"+memory);
                        context.add(note);
                        for(int i=1;i<messages.size();i++) context.add(messages.get(i));
                    }
                    return shared?ClientServerApi.turn(apiPolicy.revision(),context,tools,buildSession,false):connection.agentTurn(snapshot,context,tools,aborted,uiLiveness);
                },(name,args,stopped,alive)->{
                    if(generation!=run)throw new InterruptedException();
                    if (name.equals("read_memory") || name.equals("archive_memory")) {
                        if (!memoryAvailable) return AdvancedTools.error("请更新服务端模组以启用任务记忆");
                        try { return taskMemory.execute(name.equals("read_memory")?"read":"archive",args,memoryAccess,current); }
                        catch (ClientServerApi.Failure denied) { return AdvancedTools.error(denied.getMessage()); }
                    }
                    if (stationMode && survivalTier >= 3 && (ClientVision.isLocalCapture(name) || ClientIntegrations.NAMES.contains(name))) {
                        var check = reservation.deepCopy();
                        if (name.equals("run_extension")) {
                            var extCap = CapabilityExtensions.capabilityOf(args);
                            if (extCap == null) return AdvancedTools.error("extension_operation_unavailable");
                            check.addProperty("capability", extCap.name());
                        } else if (name.equals("read_skill")) {
                            var skillCap = AgentSkills.capabilityOf(args, ClientSettings.customSkillsDirOrNull());
                            check.addProperty("capability", skillCap.name());
                        } else {
                            check.addProperty("tool", name);
                        }
                        try { awaitStation("check",check); } catch (ClientServerApi.Failure denied) { return AdvancedTools.error(denied.getMessage()); }
                    }
                    if (name.equals("delegate_planning")) {
                        return PlanningAgents.execute(snapshot.model,args,
                            () -> stationMode && !ClientServerApi.supportsDelegation ? java.util.List.of(snapshot.model)
                                : shared ? ClientServerApi.sharedModels : connection.delegationModels(snapshot),
                            (model,task) -> {
                                if (stopped.getAsBoolean() || mc.getConnection()!=session || connection.sessionVersion()!=connectionVersion)
                                    throw new InterruptedException();
                                var sub=stationCall(java.util.UUID.randomUUID().toString(),model,true,dataId);
                                sub.addProperty("parent",buildSession);
                                var messages=new JsonArray();
                                var system=new JsonObject();system.addProperty("role","system");
                                system.addProperty("content","你是 Minecraft 规划子代理。根据交付的背景分析子任务并返回可核实的建议。不要声称已经执行游戏操作。");
                                messages.add(system);
                                var user=new JsonObject();user.addProperty("role","user");user.addProperty("content",task);messages.add(user);
                                try {
                                    if (stationMode) awaitStation("begin",sub);
                                    if (stopped.getAsBoolean()) throw new InterruptedException();
                                    if (shared) return ClientServerApi.turn(apiPolicy.revision(),messages,new JsonArray(),sub.get("run").getAsString(),true);
                                    var childSettings=AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(snapshot),ClientSettings.class);
                                    childSettings.model=model;
                                    return connection.agentTurn(childSettings,messages,new JsonArray(),()->stopped.getAsBoolean()
                                        || mc.getConnection()!=session || connection.sessionVersion()!=connectionVersion,alive);
                                } finally {
                                    if (stationMode && mc.getConnection()==session) ClientServerApi.station("end",sub);
                                }
                            },stopped);
                    }
                    if(ClientVision.isLocalCapture(name))return ClientVision.capture(args,()->generation==run && mc.getConnection()==session && mc.level==level,name.equals(ClientVision.MAP_TOOL));
                    if(ClientIntegrations.NAMES.contains(name))return ClientIntegrations.request(name,args,()->generation==run && mc.getConnection()==session && mc.level==level);
                    if(name.equals("run_server_extension")){
                        String id=args.get("id").getAsString();
                        if(!ClientServerApi.extensions.has(id) || !top.goldgom.aibotassist.api.client.AgentClientExtensions.enabled(id.split(":",2)[0]))
                            return AdvancedTools.error("extension_disabled_or_unavailable");
                    }
                    String call=java.util.UUID.randomUUID().toString();
                    CompletableFuture<JsonObject> future=new CompletableFuture<>();
                    JsonObject packet=new JsonObject();packet.addProperty("call",call);packet.addProperty("build_session",buildSession);packet.addProperty("block_limit",snapshot.blockLimit);
                    packet.addProperty("action",name.equals("observe_world")?"agent_observe":name.equals("execute_task")?"agent_execute":"agent_tool");
                    if(AgentToolCatalog.NAMES.contains(name)){packet.addProperty("tool",name);packet.add("args",args);}
                    if(name.equals("execute_task")) {packet.addProperty("id",args.get("token").getAsString());JsonObject plan=args.getAsJsonObject("plan").deepCopy();plan.addProperty("reply","");Plan.parse(plan.toString(),snapshot.blockLimit);packet.addProperty("plan",plan.toString());}
                    java.util.List<String> packets=PacketChunks.encode(packet.toString(),call);toolResults.put(call,future);
                    mc.execute(()->{
                        if(generation!=run || mc.getConnection()!=session || mc.level!=level){future.completeExceptionally(new InterruptedException());return;}
                        try{for(String part:packets)NetworkManager.sendToServer(new Wire.Up(part));}catch(Exception e){future.completeExceptionally(e);}
                    });
                    try{
                        JsonObject result=future.get(100,TimeUnit.SECONDS);
                        if(name.equals("observe_world") && result.has("status") && result.get("status").getAsString().equals("observed")
                            && (!result.has("build_protocol")||result.get("build_protocol").getAsInt()<2))throw new PiDiagnostics.IncompatibleServer();
                        if(name.equals(ClientVision.REMOTE_TOOL)&&result.has("scene_version"))return RemoteSceneRenderer.capture(result,()->generation==run&&mc.getConnection()==session&&mc.level==level);
                        return result;
                    }finally{toolResults.remove(call);}
                },text->mc.execute(()->{if(generation==run && mc.getConnection()==session && mc.level==level)display(text,AgentChatState.Role.ASSISTANT);}),()->generation!=run,
                progress->mc.execute(()->{if(generation==run && mc.getConnection()==session && mc.level==level)chat.progress(progress);}),
                step->mc.execute(()->{if(generation==run && mc.getConnection()==session && mc.level==level)chat.recordToolStep(step.turn(),step.tool(),step.argHint(),step.status(),step.durationMs());}));
                mc.execute(()->{if(generation==run && mc.getConnection()==session && mc.level==level){retryPrompt="";chat.finish(AgentChatState.Phase.COMPLETED);}});
            }catch(Exception e){mc.execute(()->{if(generation==run && mc.getConnection()==session){chat.finish(AgentChatState.Phase.FAILED);say("Pi任务停止："+PiDiagnostics.explain(e)+"；可检查状态后点击重试。");}});}
            finally{
                if(stationMode && mc.getConnection()==session) ClientServerApi.station("end",reservation);
                mc.execute(()->{if(generation==run)busy=false;});
            }
        });
    }
}

package top.goldgom.aibotassist;

import com.google.gson.*;
import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import dev.architectury.event.events.common.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.Commands;

public final class AIBotAssist {
    public static final String PRODUCT_NAME = "TokennestMinecraftDelegate";
    public static final Gson JSON = new Gson();
    public static void init() {
        StationBlocks.register();
        WirelessRedstone.register();
        ExecutorStock.registerOperations();
        HotWaterScalding.register();
        Handbook.init();
        LifecycleEvent.SETUP.register(HotWater::setup);
        TickEvent.SERVER_LEVEL_POST.register(level -> {
            if (level.getGameTime() % HotWaterCooling.TICK_INTERVAL == 0) {
                HotWaterCooling.tick(level);
            }
        });
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, Wire.Up.TYPE, Wire.Up.CODEC, (packet, context) -> {
            context.queue(() -> {
                if (context.getPlayer() instanceof ServerPlayer player) BuildService.receive(player, packet.json());
            });
        });
        if (Platform.getEnvironment() == Env.SERVER)
            NetworkManager.registerS2CPayloadType(Wire.Down.TYPE, Wire.Down.CODEC);
        LifecycleEvent.SERVER_STARTING.register(server -> {HotWater.setup();BlockPolicy.reload();HandbookConfig.reload();SurvivalAccess.applyConfiguredMode(server);ServerApiService.start(server);});
        LifecycleEvent.SERVER_STARTED.register(server -> server.getAllLevels().forEach(StationGrid::restore));
        PlayerEvent.PLAYER_JOIN.register(p->{ServerApiService.sendPolicy(p);FakePlayerService.sendProfiles(p);SurvivalAccess.sync(p,false);Handbook.syncTierForPlayer(p);Handbook.grantIfFirstJoin(p);SurvivalAccess.sendStarterChoice(p);});
        PlayerEvent.PLAYER_QUIT.register(p->{BuildService.leave(p);SurvivalAccess.leave(p);Handbook.leave(p);StationSessions.leave(p);ServerApiService.leave(p);FakePlayerService.remove(p.getUUID());});
        TickEvent.SERVER_POST.register(server -> {
            CommandConsent.tick(server);
            if (server.getTickCount() % 20 == 0) {
                server.getAllLevels().forEach(StationGrid::verifyRestored);
                StationSessions.tick(server);
                Handbook.tickSync(server);
            }
            if (server.getTickCount() % 10 == 0) server.getPlayerList().getPlayers().forEach(p -> SurvivalAccess.sync(p, false));
            BuildService.tick(server);
        });
        LifecycleEvent.SERVER_STOPPED.register(server -> {BuildService.clear();ServerApiService.clear();SurvivalAccess.clear();Handbook.clear();StationSessions.clear();CommandConsent.clear();});
        CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) -> {
            dispatcher.register(Commands.literal("aibot")
                .then(Commands.literal("approve").then(Commands.argument("id", net.minecraft.commands.arguments.UuidArgument.uuid()).executes(c -> CommandConsent.decide(c.getSource().getPlayerOrException(), net.minecraft.commands.arguments.UuidArgument.getUuid(c,"id"), true))))
                .then(Commands.literal("deny").then(Commands.argument("id", net.minecraft.commands.arguments.UuidArgument.uuid()).executes(c -> CommandConsent.decide(c.getSource().getPlayerOrException(), net.minecraft.commands.arguments.UuidArgument.getUuid(c,"id"), false))))
                .then(Commands.literal("survival").requires(s -> s.hasPermission(2) || (s.getPlayer() != null && s.getServer().isSingleplayerOwner(s.getPlayer().getGameProfile())))
                    .then(Commands.literal("tier").then(Commands.argument("value", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,4)).executes(c -> SurvivalAccess.configure(c.getSource(),true,com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"value")))))
                    .then(Commands.literal("drones")
                        .executes(c -> SurvivalAccess.configureDrones(c.getSource(), null))
                        .then(Commands.argument("limit", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, DroneFlight.MAX_DRONES))
                            .executes(c -> SurvivalAccess.configureDrones(c.getSource(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"limit")))))
                    .then(Commands.literal("rate").then(Commands.argument("value", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,20)).executes(c -> SurvivalAccess.configure(c.getSource(),false,com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"value"))))))
                .then(Commands.literal("build_station")
                    .requires(s -> s.hasPermission(2) || (s.getPlayer() != null && s.getPlayer().isCreative()))
                    .then(Commands.argument("grade", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3))
                        .executes(c -> {
                            ServerPlayer p = c.getSource().getPlayerOrException();
                            int g = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "grade");
                            net.minecraft.core.Direction front = p.getDirection().getOpposite();
                            net.minecraft.core.BlockPos termPos = p.blockPosition().relative(p.getDirection(), 3);
                            StationEntity.placeStructure(p.serverLevel(), termPos, front, g, true);
                            c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("已在前方放置 " + g + " 级形态 AI 算力服务器：" + termPos.toShortString()), true);
                            return 1;
                        }))
                    .executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        net.minecraft.core.Direction front = p.getDirection().getOpposite();
                        net.minecraft.core.BlockPos termPos = p.blockPosition().relative(p.getDirection(), 2);
                        StationEntity.placeStructure(p.serverLevel(), termPos, front, 1, true);
                        c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("已在前方放置 1 级形态 AI 算力服务器：" + termPos.toShortString()), true);
                        return 1;
                    }))
                .then(Commands.literal("build_executor")
                    .requires(s -> s.hasPermission(2) || (s.getPlayer() != null && s.getPlayer().isCreative()))
                    .executes(c -> {
                        ServerPlayer p = c.getSource().getPlayerOrException();
                        net.minecraft.core.Direction front = p.getDirection().getOpposite();
                        net.minecraft.core.BlockPos execPos = p.blockPosition().relative(p.getDirection(), 3);
                        StationEntity.placeExecutionUnit(p.serverLevel(), execPos, front, true);
                        c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("已在前方放置苍穹天车 AI 执行单元：" + execPos.toShortString()), true);
                        return 1;
                    }))
                .then(Commands.literal("reload").requires(source -> source.hasPermission(2)).executes(c -> {
                    BlockPolicy.reload();
                    HandbookConfig.reload();
                    Handbook.syncTierForAll(c.getSource().getServer());
                    c.getSource().getServer().getPlayerList().getPlayers().forEach(p -> SurvivalAccess.sync(p, false));
                    c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("AI block policy & handbook config reloaded"), false);
                    return 1;
                }))
                .then(Commands.literal("starter_choice")
                    .then(Commands.literal("mode")
                        .then(Commands.argument("value", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,3))
                            .executes(c -> SurvivalAccess.resolveStarterChoice(c.getSource().getPlayerOrException(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"value")))))
                    .then(Commands.literal("default")
                        .then(Commands.argument("value", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,3))
                            .requires(s -> s.hasPermission(2) || (s.getPlayer() != null && s.getServer().isSingleplayerOwner(s.getPlayer().getGameProfile())))
                            .executes(c -> { int mode = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"value"); HandbookConfig.setStarterMode(mode); SurvivalAccess.applyConfiguredMode(c.getSource().getServer()); c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.translatable("aibotassist.handbook.starter_default_set", net.minecraft.network.chat.Component.translatable("aibotassist.survival.tier" + mode)), true); return 1; })))
                    .then(Commands.literal("claim_portable").executes(c -> SurvivalAccess.resolveStarterChoice(c.getSource().getPlayerOrException(), true)))
                    .then(Commands.literal("challenge_rack").executes(c -> SurvivalAccess.resolveStarterChoice(c.getSource().getPlayerOrException(), false)))
                    .then(Commands.literal("on")
                        .requires(s -> s.hasPermission(2) || (s.getPlayer() != null && s.getServer().isSingleplayerOwner(s.getPlayer().getGameProfile())))
                        .executes(c -> SurvivalAccess.setStarterChoiceEnabled(c.getSource(), true)))
                    .then(Commands.literal("off")
                        .requires(s -> s.hasPermission(2) || (s.getPlayer() != null && s.getServer().isSingleplayerOwner(s.getPlayer().getGameProfile())))
                        .executes(c -> SurvivalAccess.setStarterChoiceEnabled(c.getSource(), false)))
                    .then(Commands.literal("reset")
                        .requires(s -> s.hasPermission(2) || (s.getPlayer() != null && (s.getPlayer().isCreative() || s.getServer().isSingleplayerOwner(s.getPlayer().getGameProfile()))))
                        .executes(c -> SurvivalAccess.resetStarterChoice(c.getSource()))))
                .then(Commands.literal("api").requires(source -> source.hasPermission(2))
                    .then(Commands.literal("mode")
                        .then(Commands.literal("independent").executes(c -> apiMode(c.getSource(),"independent")))
                        .then(Commands.literal("shared").executes(c -> apiMode(c.getSource(),"shared"))))
                    .then(Commands.literal("reload").executes(c -> {boolean ok=ServerApiService.reload(c.getSource().getServer());c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(ok?"AI API配置已重新加载":"API配置无效，未应用；请检查配置文件"),false);return ok?1:0;}))
                    .executes(c -> {c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("AI API模式："+ServerApiService.mode()+"；设置界面 → 服务器API，或编辑config/aibotassist-server-api.json后/aibot api reload"),false);return 1;}))
                .then(Commands.literal("ui").then(Commands.argument("target", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(c -> Handbook.sendClientUiAction(c.getSource().getPlayerOrException(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "target")))))
                .then(Commands.literal("settings").executes(c -> { BuildService.tell(c.getSource().getPlayerOrException(), "设置界面由客户端模组打开；若未弹出，请检查客户端版本。"); return 1; }))
                .then(Commands.literal("cancel").executes(c -> { BuildService.cancel(c.getSource().getPlayerOrException()); return 1; }))
                .executes(c -> { BuildService.tell(c.getSource().getPlayerOrException(), "设置：/aibot settings；聊天：@AI 你好。任务检查通过后自动执行；取消 /aibot cancel。AI 名称可在客户端设置中更改。"); return 1; }));
        });
    }
    private static int apiMode(net.minecraft.commands.CommandSourceStack source,String mode){
        boolean ok=ServerApiService.setMode(source.getServer(),mode);
        source.sendSuccess(()->net.minecraft.network.chat.Component.literal(ok?"AI API模式已切换为 "+mode:"切换失败；共享模式需先配置模型和API密钥"),false);return ok?1:0;
    }
}

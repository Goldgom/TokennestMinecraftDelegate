package top.goldgom.aibotassist;

import com.google.gson.*;
import dev.architectury.event.events.common.BlockEvent;
import dev.architectury.networking.NetworkManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

public final class BuildService {
    private static final long ANCHOR_TTL_MS = 7_200_000L, TOKEN_TTL_MS = 3_600_000L;
    private record Request(String id, BlockPos origin, String dimension, long expires, int blockLimit, String facing, String session) {
        Request renew(long nextExpires) {
            return new Request(id, origin, dimension, Math.max(expires, nextExpires), blockLimit, facing, session);
        }
    }
    private record Pending(Request request, Plan plan, long expires, Map<BlockPos, BlockState> removalStates) {}
    private static final class Job {
        final Pending pending;
        int index;
        int placedCount,removedCount;
        boolean blocksDone;
        final List<Pending> batches;
        int batchIndex,verifyIndex;
        final boolean strict;
        final StationSessions.Run submittingRun;
        boolean authorized;
        final UUID dataId;
        DroneEffects.Launch launch;
        DroneFlight flight;
        List<Pending> waves = List.of();
        int waveIndex;
        Pending remaining;
        long retryTick;
        boolean waitingForDelivery;
        Job(Pending pending, boolean strict, int drones, StationSessions.Run submittingRun, UUID dataId) {
            this.pending = pending;
            this.strict = strict;
            this.submittingRun = submittingRun;
            this.dataId = dataId;
            int batch = SurvivalAccess.droneBatchSize(drones);
            this.batches = slices(pending, strict ? batch : BuildSlices.REMOVALS, strict ? batch : BuildSlices.PLACEMENTS);
        }

        void recallUnfinished() {
            if (flight == null) return;
            var removals = new LinkedHashMap<BlockPos, BlockState>();
            var blocks = new ArrayList<Plan.Placement>();
            for (var wave : waves.subList(waveIndex, waves.size())) {
                removals.putAll(wave.removalStates);
                blocks.addAll(wave.plan.blocks());
            }
            remaining = new Pending(pending.request, new Plan("", blocks), pending.expires, removals);
            DroneEffects.cancel(flight);
            flight = null;
        }

    }
    private record ProcessingWait(UUID player,String call,String task,long deadline,boolean build) {}
    private static final List<ProcessingWait> processingWaits=new ArrayList<>();
    private static final Map<UUID,LinkedHashMap<String,JsonObject>> receipts=new HashMap<>();
    private static final Map<UUID,Set<String>> inflight=new HashMap<>();
    private static final Map<UUID,String> agentCalls = new HashMap<>();
    private static final Map<UUID,String> observations = new HashMap<>();
    private static final Map<UUID, Request> requests = new HashMap<>();
    private static final Map<UUID,BuildAnchor> anchors=new HashMap<>();
    private static final PacketChunks uploads=new PacketChunks();
    private static final Map<UUID, Job> jobs = new HashMap<>();
    static boolean isBuilding(ServerPlayer player) { return jobs.containsKey(player.getUUID()); }
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static final class Rejected extends RuntimeException {
        Rejected(String reason) { super(reason); }
    }
    private static long now() { return System.currentTimeMillis(); }
    public static void clear() { DroneEffects.clear(); FakePlayerService.clear(); anchors.clear();uploads.clear();requests.clear(); jobs.clear(); cooldowns.clear(); agentCalls.clear(); observations.clear(); WorldTools.clear(); WorldSnapshots.clear(); ProcessingService.clear(); receipts.clear();inflight.clear();processingWaits.clear(); }
    public static void tell(ServerPlayer p, String message) { p.sendSystemMessage(Component.literal("[AI] " + message)); }

    static void pulsePlayerStations(ServerPlayer p, int ticks) {
        var level = p.serverLevel();
        StationEntity active = SurvivalAccess.active(p);
        if (active != null && active.grade() > 0) {
            active.markWorking(ticks);
            for (var ex : active.linkedExecutors()) ex.markWorking(ticks);
            return;
        }
        int minCx = (p.getBlockX() - 24) >> 4, maxCx = (p.getBlockX() + 24) >> 4;
        int minCz = (p.getBlockZ() - 24) >> 4, maxCz = (p.getBlockZ() + 24) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (var be : chunk.getBlockEntities().values()) {
                    if (be instanceof StationEntity se && se.isMultiblockController()
                            && p.distanceToSqr(se.getBlockPos().getCenter()) <= 24 * 24) {
                        se.markWorking(ticks);
                    }
                }
            }
        }
    }
    private static void send(ServerPlayer p, JsonObject o) {
        String id=o.has("call")?o.get("call").getAsString():UUID.randomUUID().toString();
        for(String part:PacketChunks.encode(o.toString(),id))NetworkManager.sendToPlayer(p,new Wire.Down(part));
    }

    public static void receive(ServerPlayer p, String json) {
        String stage = "读取请求";
        String incomingCall=null;
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            String action = o.get("action").getAsString();
            if(action.equals("fragment")) {
                String id=o.get("id").getAsString();if(id.matches("[a-zA-Z0-9-]{1,64}"))incomingCall=id;
                String complete=uploads.accept(p.getUUID(),o,now());if(complete!=null)receive(p,complete);return;
            }
            if(ServerApiService.receive(p,o))return;
            if(o.has("call")) {
                incomingCall=o.get("call").getAsString();
                if(!incomingCall.matches("[a-zA-Z0-9-]{1,64}"))throw new IllegalArgumentException("invalid call id");
                var old=receipts.getOrDefault(p.getUUID(),new LinkedHashMap<>()).get(incomingCall);
                if(old!=null){send(p,old);return;}
                if(!inflight.computeIfAbsent(p.getUUID(),k->new HashSet<>()).add(incomingCall))return;
            }
            String denial = SurvivalAccess.denial(p);
            if (!denial.isEmpty() || CommandConsent.waiting(p)) {
                String reason = denial.isEmpty() ? "请先处理待授权命令" : denial;
                if (incomingCall != null) agentReply(p,incomingCall,"rejected",reason); else tell(p,reason);
                return;
            }
            var submittingRun = StationSessions.verify(p,null,null,false);
            pulsePlayerStations(p, 90);
            boolean preview=false;
            if(action.equals("agent_tool")) {
                String tool=o.get("tool").getAsString(),call=o.get("call").getAsString();
                JsonObject args=o.getAsJsonObject("args");
                if(!AgentToolCatalog.NAMES.contains(tool))throw new Rejected("工具未注册");
                stage="校验工具参数："+tool;
                try{AgentToolCatalog.validateArgs(tool,args);}catch(IllegalArgumentException invalid){agentReply(p,call,"rejected",invalid.getMessage());return;}
                StationChip requiredChip;
                if (tool.equals("run_server_extension")) {
                    var extCap = top.goldgom.aibotassist.api.AgentServerExtensions.capabilityOf(args.get("id").getAsString());
                    if (extCap == null) { agentReply(p,call,"rejected","extension_operation_unavailable"); return; }
                    requiredChip = StationChip.of(extCap);
                } else {
                    requiredChip = StationChip.forTool(tool);
                }
                StationSessions.checkChip(p, requiredChip);
                if(tool.equals("run_advanced_command")) {
                    Request observed=requests.get(p.getUUID());
                    if(observed==null||!observed.id.equals(args.get("token").getAsString())||observed.expires<now()||!observed.dimension.equals(p.level().dimension().location().toString())||jobs.containsKey(p.getUUID())){agentReply(p,call,"rejected","需重新观察或等待建造完成");return;}
                }
                boolean advanced = tool.equals("run_advanced_command");
                boolean extensionCheat = tool.equals("run_server_extension") && top.goldgom.aibotassist.api.AgentServerExtensions.cheat(args);
                boolean creativeActor = tool.equals("fakeplayer_control") && Set.of("equip","use_block","break","attack").contains(args.get("action").getAsString());
                if (SurvivalAccess.survival(p) && (advanced || creativeActor || extensionCheat)) {
                    if (!AdvancedTools.admin(p) || ((advanced || extensionCheat) && !p.hasPermissions(2))) { agentReply(p,call,"rejected","没有执行权限"); return; }
                    if (creativeActor && SurvivalAccess.strict(p)) {
                        StationEntity activeSt = SurvivalAccess.active(p);
                        if (activeSt == null || activeSt.linkedExecutors().isEmpty()) {
                            agentReply(p, call, "rejected", "选项 3/4 下操控假人需将服务器通过无线或数据线连接至在线的「AI 执行单元」");
                            return;
                        }
                    }
                    var origin = p.level().dimension();
                    CommandConsent.request(p, List.of(advanced ? args.get("command").getAsString() : tool + " " + args), () -> {
                        try {
                            if (p.level().dimension() != origin) throw new IllegalArgumentException("玩家已切换维度");
                            if (advanced) {
                                Request observed = requests.get(p.getUUID());
                                if (observed == null || observed.expires < now() || !observed.id.equals(args.get("token").getAsString())) throw new IllegalArgumentException("观察已过期");
                            }
                            StationSessions.verify(p,null,null,false);
                            StationSessions.checkChip(p, requiredChip);
                            if (!SurvivalAccess.denial(p).isEmpty()) throw new IllegalStateException("station_unavailable");
                            JsonObject result = advanced || extensionCheat ? AdvancedTools.handle(p,tool,args) : FakePlayerService.handle(p,tool,args);
                            if (!result.has("status")) result.addProperty("status",result.has("ok") && !result.get("ok").getAsBoolean() ? "rejected" : "completed");
                            result.addProperty("action","agent_result"); result.addProperty("call",call);
                            recordReceipt(p,call,result); send(p,result);
                        } catch (Exception e) { agentReply(p,call,"rejected","执行条件已改变"); }
                    }, () -> agentReply(p,call,"rejected","玩家拒绝或授权过期"));
                    return;
                }
                if(tool.equals("run_commands")) {
                    Request observed=requests.get(p.getUUID());
                    if(observed==null||!observed.id.equals(args.get("token").getAsString())){agentReply(p,call,"rejected","观察token无效");return;}
                    List<String> commands=new ArrayList<>();
                    for(JsonElement entry:args.getAsJsonArray("commands")) commands.add(CommandPolicy.normalize(entry.getAsString()));
                    Plan plan=new Plan("执行玩家指令",List.of(),commands,List.of());
                    o.addProperty("id",observed.id);o.addProperty("plan",AIBotAssist.JSON.toJson(plan));
                    action="agent_execute";
                } else if(tool.equals("preview_task")||tool.equals("build_structure")||tool.equals("repair_structure")) {
                    Request observed=requests.get(p.getUUID());
                    if(observed==null||!observed.id.equals(args.get("token").getAsString())){agentReply(p,call,"rejected","观察token无效");return;}
                    Plan plan;
                    if(tool.equals("build_structure"))plan=Structures.create(args.get("kind").getAsString(),args.get("width").getAsInt(),args.get("depth").getAsInt(),args.get("height").getAsInt(),AgentToolCatalog.fallbackMaterial(args),structurePalette(args),args.has("facing")?args.get("facing").getAsString():observed.facing,0,0,0);
                    else if(tool.equals("repair_structure")) {
                        try{plan=WorldTools.repair(p,args.get("task_id").getAsString(),observed.origin);}
                        catch(IllegalArgumentException failure){agentReply(p,call,"rejected",failure.getMessage());return;}
                    }
                    else plan=Plan.parse(args.get("plan").toString(),observed.blockLimit);
                    o.addProperty("id",observed.id);o.addProperty("plan",AIBotAssist.JSON.toJson(plan));
                    preview=tool.equals("preview_task");action="agent_execute";
                } else {
                    JsonObject result;
                    try {
                        result=switch(tool) {
                            case "inspect_inventory","query_recipes","plan_resources","find_workstations","craft_items" -> ResourceTools.handle(p,tool,args);
                            case "nearby_storage" -> NearbyStorage.handle(p,args);
                            case "process_items" -> ProcessingService.handle(p,tool,args);
                            case "get_task_status","cancel_task" -> {
                                String id=args.get("task_id").getAsString();
                                if(id.equals(agentCalls.get(p.getUUID()))) {
                                    if(tool.equals("cancel_task")){cancel(p);JsonObject done=new JsonObject();done.addProperty("status","cancelled");yield done;}
                                    JsonObject running=new JsonObject();running.addProperty("status","running");running.addProperty("task_id",id);yield running;
                                }
                                JsonObject processed=ProcessingService.handle(p,tool,args);
                                if(processed.has("status")&&processed.get("status").getAsString().equals("rejected")) {
                                    JsonObject historic=WorldTools.status(p,id);if(!historic.get("status").getAsString().equals("rejected"))yield historic;
                                }
                                yield processed;
                            }
                            case "interact_block" -> FakePlayerService.interactNearby(p,args);
                            case "fakeplayer_control","capture_fakeplayer" -> FakePlayerService.handle(p,tool,args);
                            case "machine_blueprint" -> MachineBlueprints.describe(p,args);
                            default -> AdvancedTools.NAMES.contains(tool)?AdvancedTools.handle(p,tool,args):WorldTools.handle(p,tool,args);
                        };
                    }catch(IllegalArgumentException invalid){
                        result=new JsonObject();result.addProperty("status","rejected");
                        String msg=invalid.getMessage();
                        result.addProperty("reason",msg==null||msg.isBlank()?"参数超出工具允许范围，请核对工具参数说明":DiagnosticFiles.redact(msg.substring(0,Math.min(200,msg.length()))));
                    }catch(Exception failure){result=new JsonObject();result.addProperty("status","rejected");result.addProperty("reason","参数、材料、设备或权限不满足，请检查查询结果");}
                    if(tool.equals("get_task_status")&&args.has("wait_ticks")&&result.has("status")&&Set.of("running","waiting_owner").contains(result.get("status").getAsString())) {
                        int ticks=args.get("wait_ticks").getAsBigDecimal().intValueExact();
                        if(ticks<0||ticks>1200)throw new Rejected("wait_ticks必须0到1200");
                        if(ticks>0){processingWaits.add(new ProcessingWait(p.getUUID(),call,args.get("task_id").getAsString(),p.server.getTickCount()+ticks,args.get("task_id").getAsString().equals(agentCalls.get(p.getUUID()))));return;}
                    }
                    if(!result.has("status"))result.addProperty("status",result.has("ok")&&!result.get("ok").getAsBoolean()?"rejected":"completed");
                    WorldTools.record(p,call,result.get("status").getAsString(),tool);
                    result.addProperty("action","agent_result");result.addProperty("call",call);recordReceipt(p,call,result);send(p,result);return;
                }
            }
            if (action.equals("agent_observe")) {
                if (jobs.containsKey(p.getUUID())) { agentReply(p,o.get("call").getAsString(),"rejected","已有任务执行中");return; }
                observations.put(p.getUUID(),o.get("call").getAsString());
                action="context";
            } else if (action.equals("agent_execute")) {
                String call=o.get("call").getAsString();
                if(agentCalls.containsKey(p.getUUID()) || jobs.containsKey(p.getUUID())) { agentReply(p,call,"rejected","已有任务执行中");return; }
                agentCalls.put(p.getUUID(),call);
                action="plan";
            }
            if (action.equals("context")) {
                if (jobs.containsKey(p.getUUID())) { tell(p, "已有任务执行中，请先取消。"); return; }
                if (!observations.containsKey(p.getUUID()) && now() - cooldowns.getOrDefault(p.getUUID(), 0L) < 3000) return;
                cooldowns.put(p.getUUID(), now());
                String session=o.has("build_session")?o.get("build_session").getAsString():UUID.randomUUID().toString();
                int limit=o.has("block_limit")?o.get("block_limit").getAsBigDecimal().intValueExact():Plan.DEFAULT_BLOCK_LIMIT;
                Plan.checkLimit(limit,0);String dimension=p.serverLevel().dimension().location().toString();
                BuildAnchor anchor=anchors.get(p.getUUID());
                if(anchor==null||!anchor.session().equals(session)) {
                    anchor=new BuildAnchor(session,p.blockPosition(),dimension,p.getDirection().getName(),limit,now()+ANCHOR_TTL_MS);anchors.put(p.getUUID(),anchor);
                } else {
                    anchor=anchor.reuse(session,dimension,limit,now()).renew(now()+ANCHOR_TTL_MS);
                    anchors.put(p.getUUID(),anchor);
                }
                Request r = new Request(UUID.randomUUID().toString(),anchor.origin(),dimension,now()+TOKEN_TTL_MS,limit,anchor.facing(),session);
                requests.put(p.getUUID(), r);
                JsonObject reply = new JsonObject();
                reply.addProperty("action", "context"); reply.addProperty("id", r.id);
                reply.addProperty("mode", p.gameMode.getGameModeForPlayer().getName());
                reply.add("blockPolicy",AIBotAssist.JSON.toJsonTree(BlockPolicy.snapshot().modes.get(p.gameMode.getGameModeForPlayer().getName())));
                reply.addProperty("commandPermission", p.hasPermissions(2) ? "operator" : "normal_player");
                reply.addProperty("deniedCommands", CommandPolicy.DENIED.toString());
                reply.addProperty("commandConsentRequired", SurvivalAccess.survival(p));
                reply.addProperty("survivalTier", SurvivalAccess.settings(p.server).tier);
                JsonObject inventory = new JsonObject();
                Map<String, Integer> counts = new TreeMap<>();
                for (int i = 0; i < 36; i++) {
                    ItemStack s = p.getInventory().getItem(i);
                    if (!s.isEmpty() && s.getComponentsPatch().isEmpty()) counts.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), s.getCount(), Integer::sum);
                }
                counts.forEach(inventory::addProperty); reply.add("inventory", inventory);
                String observation=observations.remove(p.getUUID());
                if(observation!=null) {
                    reply.addProperty("action","agent_result");reply.addProperty("call",observation);reply.addProperty("status","observed");
                    reply.addProperty("token",r.id);reply.addProperty("yaw",p.getYRot());reply.addProperty("facing",r.facing);
                    JsonObject origin=new JsonObject();origin.addProperty("x",r.origin.getX());origin.addProperty("y",r.origin.getY());origin.addProperty("z",r.origin.getZ());reply.add("origin",origin);
                    JsonObject player=new JsonObject();player.addProperty("x",p.blockPosition().getX());player.addProperty("y",p.blockPosition().getY());player.addProperty("z",p.blockPosition().getZ());reply.add("player_position",player);
                    if(p.serverLevel().hasChunkAt(r.origin)) {
                        int surfaceTop=p.serverLevel().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,r.origin.getX(),r.origin.getZ());
                        int groundY=Math.max(p.serverLevel().getMinBuildHeight(),surfaceTop-1);
                        BlockPos groundPos=new BlockPos(r.origin.getX(),groundY,r.origin.getZ());
                        reply.addProperty("ground_y",groundY);
                        reply.addProperty("ground_offset_y",groundY-r.origin.getY());
                        reply.addProperty("ground_block",BuiltInRegistries.BLOCK.getKey(p.serverLevel().getBlockState(groundPos).getBlock()).toString());
                    }
                    reply.addProperty("build_protocol",2);reply.addProperty("build_session",r.session);reply.addProperty("block_limit",r.blockLimit);reply.addProperty("coordinate_radius",Plan.RADIUS);
                    reply.addProperty("coordinate_frame","All x/y/z are world-axis offsets from origin, fixed for this player request. Player movement and turning do not move or rotate the build. 0 block_limit means unlimited count.");
                    JsonArray terrain=new JsonArray();
                    // 9x5x9 non-air sample. No block entity contents, NBT or private inventories.
                    for(int x=-4;x<=4;x++)for(int y=-2;y<=2;y++)for(int z=-4;z<=4;z++) {
                        BlockPos pos=r.origin.offset(x,y,z);if(!p.serverLevel().hasChunkAt(pos))continue;
                        var block=p.serverLevel().getBlockState(pos);if(block.isAir() || terrain.size()>=192)continue;
                        JsonObject b=new JsonObject();b.addProperty("x",x);b.addProperty("y",y);b.addProperty("z",z);
                        b.addProperty("block",BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString());
                        b.addProperty("replaceable",block.canBeReplaced());b.addProperty("unbreakable",block.getDestroySpeed(p.serverLevel(),pos)<0);terrain.add(b);
                    }
                    reply.add("terrain",terrain);reply.addProperty("terrainTruncated",terrain.size()>=192);
                }
                if(observation!=null)recordReceipt(p,observation,reply);
                send(p, reply);
            } else if (action.equals("plan")) {
                if (jobs.containsKey(p.getUUID())) { tell(p, "已有任务执行中，请先取消。"); return; }
                Request r = requests.get(p.getUUID());
                if (r == null || r.expires < now() || !r.id.equals(o.get("id").getAsString())) { finishAgent(p,"rejected","观察token无效或已过期，请先调用observe_world获取最新token");return; }
                r = r.renew(now() + TOKEN_TTL_MS);
                requests.put(p.getUUID(), r);
                BuildAnchor existingAnchor = anchors.get(p.getUUID());
                if (existingAnchor != null && existingAnchor.session().equals(r.session)) {
                    anchors.put(p.getUUID(), existingAnchor.renew(now() + ANCHOR_TTL_MS));
                }
                stage = "解析建造方案";
                Plan plan = Plan.parse(o.get("plan").getAsString(),r.blockLimit);
                plan = new Plan(plan.reply(),SpecialPlacement.expand(plan.blocks()),plan.commands(),plan.removals());
                if (!plan.hasActions()) {finishAgent(p,"completed","空任务，无世界修改");return;}
                if (p.isSpectator()) { tell(p, "旁观模式只能聊天。");finishAgent(p,"rejected","旁观模式只能聊天"); return; }
                Map<BlockPos, BlockState> rawRemovals = new LinkedHashMap<>();
                for (var b : plan.removals()) {
                    var pos = r.origin.offset(b.x(), b.y(), b.z());
                    if (isAlreadyClearedInBounds(p.serverLevel(), pos)) continue;
                    rawRemovals.put(pos, p.serverLevel().getBlockState(pos));
                }
                // Resolve physical obstruction locally, without another paid model call.
                for (var b : plan.blocks()) {
                    var pos = r.origin.offset(b.x(), b.y(), b.z());
                    var existing = p.serverLevel().getBlockState(pos);
                    if (!existing.isAir() && !existing.canBeReplaced()) rawRemovals.putIfAbsent(pos, existing);
                }
                if (rawRemovals.isEmpty() && plan.blocks().isEmpty() && plan.commands().isEmpty()) {
                    finishAgent(p, "completed", "目标位置已是空气，无需额外拆除");
                    return;
                }
                Map<BlockPos, BlockState> removalStates = sortRemovalsTopDown(rawRemovals);
                Plan.checkLimit(r.blockLimit,(long)removalStates.size()+plan.blocks().size());
                WorkstationAssembly.preflight(p.serverLevel(),r.origin,plan);
                Pending task = new Pending(r, plan, now() + TOKEN_TTL_MS, removalStates);
                stage = "校验游戏状态、区域、工具和材料";
                validate(p, task);
                if(preview){finishAgent(p,"completed","预检通过，尚未执行、未扣材料");return;}
                WorldTools.blueprint(p,agentCalls.getOrDefault(p.getUUID(),r.id),r.origin,plan);
                Job job = new Job(task, SurvivalAccess.strict(p), SurvivalAccess.activeDroneCount(p), submittingRun, SurvivalAccess.dataId(p));
                if (SurvivalAccess.survival(p) && !plan.commands().isEmpty()) {
                    CommandConsent.request(p, plan.commands(), () -> { job.authorized = true; startJob(p, job); },
                        () -> finishAgent(p,"rejected","玩家拒绝或授权过期"));
                    return;
                }
                startJob(p, job);
                if (!plan.commands().isEmpty()) {
                    tell(p, "AI 提交 " + plan.commands().size() + " 条命令（按你的当前权限执行，不提升 OP）：");
                    for (String command : plan.commands()) tell(p, "/" + command);
                    tell(p, "命令可能改变世界或影响其他玩家，执行后不自动撤销。");
                } else tell(p, "方案包含 " + plan.blocks().size() + " 个放置、" + task.removalStates.size() + " 个拆除/清障；原点 " + r.origin.toShortString() + "。材料：" + SpecialPlacement.costs(plan.blocks()));
                tell(p, "检查通过，任务将自动执行。取消排队/后续操作可用 /aibot cancel；已执行部分不会自动撤销。");
            }
        } catch (Rejected e) { tell(p, "请求被拒绝：" + e.getMessage());finishAgent(p,"rejected",e.getMessage());if(incomingCall!=null&&!receipts.getOrDefault(p.getUUID(),new LinkedHashMap<>()).containsKey(incomingCall))agentReply(p,incomingCall,"rejected",e.getMessage()); }
        catch (IllegalArgumentException invalid) {
            String msg = invalid.getMessage() == null || invalid.getMessage().isBlank()
                ? ("参数校验未通过：" + stage)
                : DiagnosticFiles.redact(invalid.getMessage().substring(0, Math.min(220, invalid.getMessage().length())));
            finishAgent(p, "rejected", msg);
            if (incomingCall != null && !receipts.getOrDefault(p.getUUID(), new LinkedHashMap<>()).containsKey(incomingCall)) {
                agentReply(p, incomingCall, "rejected", msg);
            }
        }
        catch (Exception e) {
            String code = UUID.randomUUID().toString().substring(0,8);
            org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger("aibotassist");
            logger.error("AI request failed [{}] stage={} exception={}", code, stage, e.getClass().getName());
            for (StackTraceElement frame : e.getStackTrace()) logger.error("AI diagnostic [{}] at {}", code, frame);
            finishAgent(p,"rejected","处理失败："+stage+"，诊断编号"+code);
            if(incomingCall!=null&&!receipts.getOrDefault(p.getUUID(),new LinkedHashMap<>()).containsKey(incomingCall))agentReply(p,incomingCall,"rejected","参数或状态错误，诊断编号"+code);
            tell(p, "请求在“" + stage + "”阶段失败，诊断编号 " + code + "；请查看服务端日志。未执行操作。");
        }
    }
    private static boolean isAlreadyClearedInBounds(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos)
            && level.hasChunkAt(pos)
            && level.getWorldBorder().isWithinBounds(pos)
            && level.getBlockState(pos).isAir();
    }
    private static Map<BlockPos, BlockState> sortRemovalsTopDown(Map<BlockPos, BlockState> input) {
        List<Map.Entry<BlockPos, BlockState>> entries = new ArrayList<>(input.entrySet());
        entries.sort(Comparator
            .comparingInt((Map.Entry<BlockPos, BlockState> e) -> -SpecialPlacement.supportTier(e.getValue()))
            .thenComparingInt(e -> -e.getKey().getY()));
        Map<BlockPos, BlockState> ordered = new LinkedHashMap<>(entries.size());
        for (var e : entries) ordered.put(e.getKey(), e.getValue());
        return Collections.unmodifiableMap(ordered);
    }
    private static List<Pending> slices(Pending full, int removalLimit, int placementLimit) {
        List<Pending> result=new ArrayList<>();
        Map<BlockPos,BlockState> removals=new LinkedHashMap<>();
        for(var entry:full.removalStates.entrySet()) {
            removals.put(entry.getKey(),entry.getValue());
            if(removals.size()==removalLimit){
                result.add(new Pending(full.request,new Plan("",List.of()),full.expires,Collections.unmodifiableMap(new LinkedHashMap<>(removals))));
                removals.clear();
            }
        }
        if(!removals.isEmpty()){
            result.add(new Pending(full.request,new Plan("",List.of()),full.expires,Collections.unmodifiableMap(new LinkedHashMap<>(removals))));
        }
        for(var blocks:BuildSlices.partition(full.plan.blocks(),placementLimit)) {
            result.add(new Pending(full.request,new Plan("",blocks),full.expires,Map.of()));
        }
        return List.copyOf(result);
    }
    private static Map<String,String> structurePalette(JsonObject args) {
        Map<String,String> palette=new HashMap<>();
        if(args.has("palette"))for(var entry:args.getAsJsonObject("palette").entrySet())palette.put(entry.getKey(),entry.getValue().getAsString());
        return palette;
    }
    private static void startJob(ServerPlayer p, Job job) {
        jobs.put(p.getUUID(), job);
        String call = agentCalls.get(p.getUUID());
        if (call != null && !job.batches.isEmpty()) {
            JsonObject queued = new JsonObject();
            queued.addProperty("action","agent_result"); queued.addProperty("call",call); queued.addProperty("status","running");
            queued.addProperty("task_id",call); queued.addProperty("reason","无人机蜂群正在飞往目标坐标施工（远距离耗时更长）；请用 get_task_status 和 wait_ticks 查询进度，勿重复提交");
            recordReceipt(p,call,queued); send(p,queued);
        }
    }

    private static void recordReceipt(ServerPlayer p,String call,JsonObject result) {
        inflight.computeIfAbsent(p.getUUID(),k->new HashSet<>()).remove(call);
        var cache=receipts.computeIfAbsent(p.getUUID(),k->new LinkedHashMap<>());cache.put(call,result.deepCopy());
        while(cache.size()>64)cache.remove(cache.keySet().iterator().next());
    }
    private static void agentReply(ServerPlayer p,String call,String status,String reason) {
        JsonObject reply=new JsonObject();reply.addProperty("action","agent_result");reply.addProperty("call",call);
        reply.addProperty("status",status);reply.addProperty("reason",reason);reply.addProperty("task_id",call);recordReceipt(p,call,reply);send(p,reply);
    }
    private static void finishAgent(ServerPlayer p,String status,String reason) {
        String call=agentCalls.remove(p.getUUID());if(call!=null){WorldTools.record(p,call,status,reason);agentReply(p,call,status,reason);}
    }
    private static BlockState state(Plan.Placement b) {
        try {return SpecialPlacement.state(b);}catch(IllegalArgumentException e){throw new Rejected("方块ID或状态无效："+b.block());}
    }
    private static void location(ServerPlayer p, Pending task) {
        long maxDist = (long) Plan.RADIUS * 2L;
        if (!p.isAlive() || p.isSpectator()
            || !p.serverLevel().dimension().location().toString().equals(task.request.dimension)
            || p.blockPosition().distSqr(task.request.origin) > maxDist * maxDist) {
            requests.remove(p.getUUID());
            anchors.remove(p.getUUID());
            throw new Rejected("玩家已离开原建造区域（超过" + maxDist + "格）、切换维度或处于旁观状态，请重新调用 observe_world 获取最新原点与 token");
        }
    }
    private static void target(ServerPlayer p, BlockPos pos, BlockState state) { target(p, pos, state, false); }
    private static void target(ServerPlayer p, BlockPos pos, BlockState state, boolean clearing) {
        var level = p.serverLevel();
        try{BlockPolicy.check(p,BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(),false);}catch(IllegalArgumentException e){throw new Rejected(e.getMessage());}
        String at = "（" + pos.toShortString() + "）";
        if (level.isOutsideBuildHeight(pos)) throw new Rejected("目标超出建造高度" + at);
        if (!level.hasChunkAt(pos)) throw new Rejected("目标区块尚未加载" + at);
        if (!level.getWorldBorder().isWithinBounds(pos)) throw new Rejected("目标超出世界边界" + at);
        BlockState existing = level.getBlockState(pos);
        if (!clearing && !existing.isAir() && (!existing.canBeReplaced() || !existing.getFluidState().isEmpty() || level.getBlockEntity(pos) != null))
            throw new Rejected("目标被 " + BuiltInRegistries.BLOCK.getKey(existing.getBlock()) + " 占用" + at + "；请指定空地或先要求拆除");
        if (!level.mayInteract(p, pos)) throw new Rejected("出生点或区域保护不允许操作" + at);
        if (!p.mayBuild()) throw new Rejected("当前游戏模式不允许建造" + at);
        var shape = state.getCollisionShape(level, pos);
        if (!shape.isEmpty() && !level.getEntities(p, shape.bounds().move(pos), e -> e instanceof net.minecraft.world.entity.LivingEntity && !e.isSpectator()).isEmpty())
            throw new Rejected("目标位置有玩家或生物" + at);
        if (!shape.isEmpty() && shape.bounds().move(pos).intersects(p.getBoundingBox()))
            throw new Rejected("目标位置与你重叠" + at + "；请移开后重试");
        if (BlockEvent.PLACE.invoker().placeBlock(level, pos, state, p).isFalse())
            throw new Rejected("区域保护模组拒绝放置" + at);
    }
    private static void validate(ServerPlayer p, Pending task) {
        location(p, task);
        for (String command : task.plan.commands()) parseCommand(p, command);
        if (SurvivalAccess.strict(p) && (!task.plan.blocks().isEmpty() || !task.removalStates.isEmpty())) {
            StationEntity st = SurvivalAccess.active(p);
            var execs = st == null ? List.<StationEntity>of() : st.linkedExecutors();
            if (execs.isEmpty()) {
                throw new Rejected("选项 3/4 下执行方块建造与挖掘需将算力服务器通过无线或数据线连接至在线的「AI 执行单元」");
            }
            if (SurvivalAccess.activeDroneCount(p) <= 0) {
                throw new Rejected("AI 执行单元无人机机库为空：请将「工程蜂群无人机」放入执行单元的无人机储存箱");
            }
        }
        for (var entry : task.removalStates.entrySet()) {
            if (isAlreadyClearedInBounds(p.serverLevel(), entry.getKey())) continue;
            removalTarget(p, entry.getKey(), entry.getValue());
            if (SurvivalAccess.strict(p) && SurvivalAccess.active(p).miningTool(entry.getValue()).isEmpty())
                throw new Rejected("请先在已连接的执行单元装入采掘工具");
        }
        for (Plan.Placement b : task.plan.blocks()) {
            SpecialPlacement.blockArgument(b,p.isCreative());
            var pos = task.request.origin.offset(b.x(), b.y(), b.z());
            target(p, pos, state(b), task.removalStates.containsKey(pos));
        }
        if (!p.isCreative() && !task.plan.blocks().isEmpty()) prepareResources(p, task);
    }
    private static AutoCrafting.Result prepareResources(ServerPlayer p, Pending task) {
        try {
            return AutoCrafting.prepare(p,new TreeMap<>(SpecialPlacement.costs(task.plan.blocks())));
        } catch (AutoCrafting.Unavailable failure) {
            throw new Rejected(failure.getMessage());
        }
    }
    private static void removalTarget(ServerPlayer p, BlockPos pos, BlockState expected) {
        var level = p.serverLevel();
        BlockState actual = level.getBlockState(pos);
        try{BlockPolicy.check(p,BuiltInRegistries.BLOCK.getKey(actual.getBlock()).toString(),true);}catch(IllegalArgumentException e){throw new Rejected(e.getMessage());}
        if (level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
            || !actual.equals(expected) || actual.isAir() || (!p.isCreative() && actual.getDestroySpeed(level, pos) < 0)
            || !actual.getFluidState().isEmpty() || level.getBlockEntity(pos) != null
            || !level.mayInteract(p, pos) || !p.mayBuild()
            || BlockEvent.BREAK.invoker().breakBlock(level, pos, actual, p, null).isFalse())
            throw new Rejected("无法拆除 " + BuiltInRegistries.BLOCK.getKey(actual.getBlock()) + "（" + pos.toShortString() + "）：目标已改变、不可挖掘、含液体/方块实体或区域受保护");
    }
    private static ItemStack builtInTool(BlockState block) {
        ItemStack best=ItemStack.EMPTY;
        for (var item:List.of(Items.DIAMOND_PICKAXE,Items.DIAMOND_AXE,Items.DIAMOND_SHOVEL,Items.DIAMOND_HOE,Items.SHEARS,Items.DIAMOND_SWORD)) {
            var tool=new ItemStack(item);
            if ((!block.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(block))
                    && tool.getDestroySpeed(block)>best.getDestroySpeed(block)) best=tool;
        }
        return best;
    }
    private static void executeBatch(ServerPlayer p, Job job, Pending task) throws Exception {
        boolean paid = !p.isCreative() && !task.plan.blocks().isEmpty();
        // Plan completely on a copied inventory before committing any crafting effects.
        if (paid) {
            var crafting = prepareResources(p,task);
            AutoCrafting.commit(p,crafting,SpecialPlacement.costs(task.plan.blocks()));
            if (crafting.crafts()>0) tell(p,"已按原版配方完成 " + crafting.crafts() + " 次合成。");
        }
        Set<BlockPos> placed = new HashSet<>();
        try {
            var station = job.strict ? SurvivalAccess.active(p) : null;
            for (var entry : task.removalStates.entrySet()) {
                BlockPos pos=entry.getKey();
                if (isAlreadyClearedInBounds(p.serverLevel(), pos)) continue;
                removalTarget(p,pos,entry.getValue());
                var block=entry.getValue();
                ItemStack tool=job.strict || p.isCreative() ? ItemStack.EMPTY : builtInTool(block);
                if (job.strict) {
                    if (station==null) throw new Rejected("工作站已断开");
                    tool=station.miningTool(block);
                    if (tool.isEmpty()) throw new Rejected("执行单元的工具已耗尽，请补充工具");
                }
                var level=p.serverLevel();
                if (!Salvage.mine(p,block,pos,tool)) throw new Rejected("背包和物品交换端口空间不足，或方块无法拆除："+pos.toShortString());
                if (station!=null && !tool.isEmpty()) {
                    var host = station.miningToolHost(tool);
                    tool.mineBlock(level,block,pos,p);
                    if (host != null) host.setChanged(); else station.setChanged();
                }
                if (!p.serverLevel().getBlockState(pos).isAir()) throw new Rejected("清障失败，已停止后续建造");
                job.removedCount++;
            }
            // Exact state/NBT support: a bounded batch in the same server tick, each command generated locally.
            // Defer neighbor notifications until doors/beds have both parts, avoiding orphan drops/refunds.
            for (var block:task.plan.blocks()) {
                BlockPos pos=task.request.origin.offset(block.x(),block.y(),block.z());
                target(p,pos,state(block));
                String argument=SpecialPlacement.blockArgument(block,p.isCreative());
                var parsed=net.minecraft.commands.arguments.blocks.BlockStateParser.parseForBlock(p.serverLevel().holderLookup(net.minecraft.core.registries.Registries.BLOCK),argument,true);
                if (parsed.nbt() == null && p.serverLevel().getBlockState(pos).equals(parsed.blockState())) {
                    placed.add(pos);job.placedCount++;continue;
                }
                var input=new net.minecraft.commands.arguments.blocks.BlockInput(parsed.blockState(),parsed.properties().keySet(),parsed.nbt());
                if(!input.place(p.serverLevel(),pos,2))
                    throw new Rejected("方块放置失败：" + BuiltInRegistries.BLOCK.getKey(parsed.blockState().getBlock()) + "（" + pos.toShortString() + "）缺少合法依附支撑面（如火把/红石粉/中继器/拉杆后方或下方为空气）");
                placed.add(pos);job.placedCount++;
            }
            for(var block:task.plan.blocks()) {
                BlockPos pos=task.request.origin.offset(block.x(),block.y(),block.z());
                p.serverLevel().updateNeighborsAt(pos,state(block).getBlock());
            }
            for(var block:task.plan.blocks()) {
                BlockPos pos=task.request.origin.offset(block.x(),block.y(),block.z());
                if(!SpecialPlacement.matches(block,p.serverLevel().getBlockState(pos)))throw new Rejected("方块因支撑或邻居规则发生变化："+pos.toShortString()+"；可能部分完成，不重复退款");
            }
            if (placed.size()!=task.plan.blocks().size()) throw new IllegalStateException("部分放置失败");
        } finally {
            if (paid) {
                Map<String,Integer> paidCosts=SpecialPlacement.costs(task.plan.blocks());
                // A paired block counts as one item only once. Never refund a surviving half.
                List<Plan.Placement> successful=task.plan.blocks().stream().filter(b->placed.contains(task.request.origin.offset(b.x(),b.y(),b.z()))).toList();
                Map<String,Integer> spent=SpecialPlacement.costs(successful);
                for(var entry:paidCosts.entrySet()) {
                    int refund=entry.getValue()-spent.getOrDefault(entry.getKey(),0);
                    if(refund>0){ItemStack stack=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(entry.getKey())),refund);if(!p.getInventory().add(stack))p.drop(stack,false);}
                    if((entry.getKey().equals("minecraft:water_bucket")||entry.getKey().equals("minecraft:lava_bucket"))) {
                        int used=spent.getOrDefault(entry.getKey(),0);if(used>0){ItemStack buckets=new ItemStack(net.minecraft.world.item.Items.BUCKET,used);if(!p.getInventory().add(buckets))p.drop(buckets,false);}
                    }
                }
                p.getInventory().setChanged();
            }
        }
    }
    private static void generatedCommand(ServerPlayer p, String command) throws Exception {
        // Only this internal path receives permission 2, and only generated setblock/fill strings.
        // Model-provided general commands NEVER use this source.
        var dispatcher=p.server.getCommands().getDispatcher();
        String root=command.substring(0,command.indexOf(' '));
        String name=dispatcher.getRoot().getChild("minecraft:"+root)!=null ? "minecraft:"+root : root;
        int result=dispatcher.execute(name+command.substring(root.length()),p.createCommandSourceStack().withPermission(2).withSuppressedOutput());
        if(result<=0) throw new IllegalStateException("批量指令执行失败");
    }
    private static com.mojang.brigadier.ParseResults<net.minecraft.commands.CommandSourceStack> parseCommand(ServerPlayer p, String command) {
        CommandPolicy.normalize(command);
        var dispatcher = p.server.getCommands().getDispatcher();
        String root = CommandPolicy.root(command);
        // Only a known vanilla namespaced registration; no mod aliases, redirects or wrapper commands.
        var node = dispatcher.getRoot().getChild("minecraft:" + root);
        if (node == null) node = dispatcher.getRoot().getChild(root);
        if (node == null || node.getRedirect() != null || !node.canUse(p.createCommandSourceStack()))
            throw new Rejected("命令不是受支持的原版命令，或玩家没有执行权限：" + root);
        String normalized = CommandPolicy.normalize(command);
        int space = normalized.indexOf(' ');
        String canonical = node.getName() + (space < 0 ? "" : normalized.substring(space));
        var parsed = dispatcher.parse(canonical, p.createCommandSourceStack());
        if (parsed.getReader().canRead() || !parsed.getExceptions().isEmpty()) throw new Rejected("命令参数错误或玩家没有权限：" + root);
        return parsed;
    }
    static void leave(ServerPlayer p) {
        var id = p.getUUID();
        CommandConsent.cancel(p);
        var job = jobs.remove(id);
        if (job != null) DroneEffects.cancel(job.flight);
        requests.remove(id); anchors.remove(id); observations.remove(id);
        agentCalls.remove(id); receipts.remove(id); inflight.remove(id); uploads.cancel(id);
        processingWaits.removeIf(wait -> id.equals(wait.player()));
    }

    public static void cancel(ServerPlayer p) {
        CommandConsent.cancel(p);
        FakePlayerService.remove(p.getUUID());
        uploads.cancel(p.getUUID());anchors.remove(p.getUUID());requests.remove(p.getUUID()); var job = jobs.remove(p.getUUID());
        if (job != null) DroneEffects.cancel(job.flight);
        observations.remove(p.getUUID()); finishAgent(p,"partial_possible","玩家取消，已执行部分可能保留"); tell(p, "已取消，已建造部分保留。");
    }
    private static List<BlockPos> collectBatchTargets(Pending batch) {
        List<BlockPos> all = new ArrayList<>(batch.removalStates.size() + batch.plan.blocks().size());
        all.addAll(batch.removalStates.keySet());
        for (var b : batch.plan.blocks()) {
            if (SpecialPlacement.isUpperOrHead(b)) continue;
            all.add(batch.request.origin.offset(b.x(), b.y(), b.z()));
        }
        return all;
    }

    private static int workTicks(ServerPlayer p, Pending wave, int drones) {
        if (!SurvivalAccess.strict(p)) return 6;
        int cells = wave.plan.blocks().size() + wave.removalStates.size();
        int baseRate = SurvivalAccess.settings(p.server).rate;
        int rate = Math.min(baseRate, SurvivalAccess.effectiveRate(baseRate, drones));
        int ticks = Math.max(4, Math.ceilDiv(20 * cells, rate));
        if (!wave.removalStates.isEmpty()) {
            var rack = SurvivalAccess.active(p);
            for (var entry : wave.removalStates.entrySet()) {
                var block = entry.getValue();
                var tool = rack.miningTool(block);
                float hardness = block.getDestroySpeed(p.serverLevel(), entry.getKey());
                int factor = !block.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(block) ? 30 : 100;
                ticks = Math.max(ticks, (int)Math.ceil(hardness * factor / Math.max(1, tool.getDestroySpeed(block))));
            }
        }
        return ticks;
    }

    public static void tick(MinecraftServer server) {
        DroneEffects.tick(); FakePlayerService.tick(server);ProcessingService.tick(server);
        var waits=processingWaits.iterator();
        while(waits.hasNext()) {
            var wait=waits.next();var player=server.getPlayerList().getPlayer(wait.player());
            if(player==null){waits.remove();continue;}
            JsonObject args=new JsonObject();args.addProperty("task_id",wait.task());
            JsonObject result;
            if (!wait.build()) result = ProcessingService.handle(player,"get_task_status",args);
            else if (wait.task().equals(agentCalls.get(player.getUUID()))) {
                result = new JsonObject(); result.addProperty("task_id",wait.task()); result.addProperty("status","running");
            } else {
                result = WorldTools.status(player,wait.task());
            }
            String status=result.has("status")?result.get("status").getAsString():"rejected";
            if(!Set.of("running","waiting_owner").contains(status)||server.getTickCount()>=wait.deadline()) {
                result.addProperty("action","agent_result");result.addProperty("call",wait.call());recordReceipt(player,wait.call(),result);send(player,result);waits.remove();
            }
        }
        int budget = 128;
        var iterator = jobs.entrySet().iterator();
        while (iterator.hasNext() && budget > 0) {
            var entry = iterator.next();
            ServerPlayer p = server.getPlayerList().getPlayer(entry.getKey());
            Job j = entry.getValue();
            if (p == null) { DroneEffects.cancel(j.flight); agentCalls.remove(entry.getKey()); iterator.remove(); continue; }
            try {
                String denial = SurvivalAccess.denial(p);
                if (!denial.isEmpty()) throw new Rejected(denial);
                // A timed build can finish after its model turn has released the compute slot.
                if ((j.submittingRun != null) != StationSessions.clustered(p)) throw new Rejected("游戏模式已改变，请重新提交任务");
                if (j.submittingRun != null && !j.submittingRun.connected(p)) throw new Rejected("需要重新接入提交任务的工作站和数据模块");
                if (j.strict != SurvivalAccess.strict(p)) throw new Rejected("生存模式已改变，请重新提交任务");
                if (SurvivalAccess.survival(p) && !j.pending.plan.commands().isEmpty() && !j.authorized) throw new Rejected("命令需要重新授权");
                location(p, j.pending);
                if (!j.blocksDone) {
                    if(j.batchIndex<j.batches.size()) {
                        long nowTick = p.serverLevel().getGameTime();
                        if (nowTick < j.retryTick) continue;
                        if (j.flight == null) {
                            if (!Objects.equals(SurvivalAccess.dataId(p), j.dataId)) throw new Rejected("已切换终端或数据模块，原建造任务停止");
                            Pending batch = j.remaining == null ? j.batches.get(j.batchIndex) : j.remaining;
                            j.launch = DroneEffects.launch(p, collectBatchTargets(batch).getFirst());
                            int available = DroneEffects.available(j.launch);
                            if (available == 0) continue;
                            validate(p, batch);
                            j.waves = slices(batch, available, available);
                            var sites = j.waves.stream().map(BuildService::collectBatchTargets).toList();
                            var work = j.waves.stream().map(wave -> workTicks(p, wave, available)).toList();
                            var flight = DroneFlight.plan(j.launch.position(), nowTick + DroneFlight.LAUNCH_DELAY, sites, work, j.strict);
                            DroneEffects.dispatch(p, j.launch, flight, j.strict);
                            j.flight = flight;
                            j.waveIndex = 0;
                            j.remaining = null;
                            continue;
                        }
                        if (nowTick < j.flight.placementTick(j.waveIndex)) continue;
                        if (!Objects.equals(SurvivalAccess.dataId(p), j.dataId) || !DroneEffects.connected(p, j.launch))
                            throw new Rejected("原终端或执行节点已断开，建造任务停止");
                        if (nowTick >= j.flight.start() + j.flight.waves().get(j.waveIndex).finish()) {
                            j.recallUnfinished();
                            continue;
                        }
                        Pending wave = j.waves.get(j.waveIndex);
                        validate(p, wave);
                        executeBatch(p, j, wave);
                        j.waitingForDelivery = false;
                        budget -= wave.plan.blocks().size() + wave.removalStates.size();
                        if (++j.waveIndex < j.waves.size()) continue;
                        j.flight = null; // The hangar reservation remains until the drones return.
                        j.batchIndex++;
                        if(j.batchIndex<j.batches.size())continue;
                    }
                    // Verify the complete submitted plan after all slices, including earlier supports.
                    int end=Math.min(j.verifyIndex+128,j.pending.plan.blocks().size());
                    for(;j.verifyIndex<end;j.verifyIndex++) {
                        var block=j.pending.plan.blocks().get(j.verifyIndex);BlockPos pos=j.pending.request.origin.offset(block.x(),block.y(),block.z());
                        if(!p.serverLevel().hasChunkAt(pos)||!SpecialPlacement.matches(block,p.serverLevel().getBlockState(pos)))throw new Rejected("整体验证发现方块不一致："+pos.toShortString());
                    }
                    budget-=128;
                    if(j.verifyIndex<j.pending.plan.blocks().size())continue;
                    j.blocksDone=true;
                    if(!j.pending.plan.blocks().isEmpty()||!j.pending.removalStates.isEmpty())tell(p,"清障/建造及整批验证完成：放置 "+j.placedCount+"，拆除 "+j.removedCount+"，分 "+j.batches.size()+" 批执行。");
                }
                if (j.index < j.pending.plan.commands().size()) {
                    var parsed = parseCommand(p, j.pending.plan.commands().get(j.index));
                    int result = server.getCommands().getDispatcher().execute(parsed);
                    budget--;
                    if (result <= 0) throw new IllegalStateException("命令报告失败");
                    j.index++;
                    tell(p, "命令执行成功：" + j.index + "/" + j.pending.plan.commands().size());
                }
                if (j.index == j.pending.plan.commands().size()) { tell(p, "任务完成。");finishAgent(p,"completed","服务器确认任务阶段完成"); iterator.remove(); }
            } catch (ExecutorStock.InTransit delivery) {
                if (!j.waitingForDelivery) {
                    j.waitingForDelivery=true;
                    tell(p,"正在等待机械动力包裹送达 "+delivery.address);
                }
                j.recallUnfinished();
                j.retryTick=p.serverLevel().getGameTime()+20L;
            } catch (Exception e) { DroneEffects.cancel(j.flight); requests.remove(p.getUUID()); finishAgent(p,"partial_possible",e instanceof Rejected?e.getMessage():"执行异常，可能部分生效；先观察再决定后续操作"); if (e instanceof Rejected) tell(p,e.getMessage()); tell(p, "任务已停止：已放置 " + j.placedCount + " 格、拆除 " + j.removedCount + " 格、完成命令 " + j.index + " 条。已执行部分保留，不自动重试或撤销。"); iterator.remove(); }
        }
        long time = now();uploads.expire(time);
        anchors.keySet().removeIf(id->server.getPlayerList().getPlayer(id)==null);
        requests.values().removeIf(r -> r.expires < time);
        cooldowns.entrySet().removeIf(e -> time - e.getValue() > 120_000);
    }
}


package top.goldgom.aibotassist;

import com.google.gson.*;
import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Dedicated/integrated server API policy and shared-provider relay, never executes client tools. */
public final class ServerApiService {
    private record Pending(ServerPlayer player,String call,String revision,CompletableFuture<JsonObject> future){}
    private static ServerApiConfig config=new ServerApiConfig();
    private static String revision=UUID.randomUUID().toString();
    private static String configError="",worldId="";
    private static final SharedApiRequests gate=new SharedApiRequests();
    private static final Map<SharedApiRequests.Slot,Pending> pending=new HashMap<>();
    private ServerApiService(){}
    private static Path path(){return Platform.getConfigFolder().resolve("aibotassist-server-api.json");}
    public static boolean canManage(ServerPlayer p){return AdvancedTools.admin(p);}
    public static void start(MinecraftServer server){clear();try{worldId=WorldIdentity.load(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));}catch(Exception e){worldId=UUID.randomUUID().toString();org.slf4j.LoggerFactory.getLogger("aibotassist").error("Cannot persist save identity; chat identity is temporary for this server run");}reload(server);}
    private static JsonObject publicPolicy(ServerPlayer p){JsonObject o=config.publicView(revision,canManage(p));SurvivalAccess.dataProfile(p,o);o.addProperty("world_id",worldId);o.addProperty("station_protocol",3);o.add("extensions",top.goldgom.aibotassist.api.AgentServerExtensions.catalog());return o;}
    public static boolean reload(MinecraftServer server){
        try{ServerApiConfig next=ServerApiConfig.load(path());apply(server,next);configError="";return true;}
        catch(Exception e){configError="服务器API配置无效，未应用；请管理员检查配置文件。";org.slf4j.LoggerFactory.getLogger("aibotassist").error("Server API configuration invalid/unreadable; no credentials logged");return false;}
    }
    private static void apply(MinecraftServer server,ServerApiConfig next){
        cancelAll("管理员已更改API策略，请重新发送消息");config=next;revision=UUID.randomUUID().toString();configError="";
        if(server.getPlayerList()!=null)for(ServerPlayer player:server.getPlayerList().getPlayers())sendPolicy(player);
    }
    public static void clear(){var old=new ArrayList<>(pending.values());pending.clear();gate.clear();for(Pending p:old)p.future.cancel(true);config=new ServerApiConfig();revision=UUID.randomUUID().toString();configError="";}
    public static boolean setMode(MinecraftServer server,String mode){try{var a=new JsonObject();a.addProperty("mode",mode);ServerApiConfig next=config.updated(a);next.save(path());apply(server,next);return true;}catch(Exception e){return false;}}
    static String stationModel(JsonObject args, boolean allowChild) {
        if (config.shared() && !allowChild) return config.model;
        String model=args.get("model").getAsString();
        if (config.shared() && !config.eligibleModels().contains(model)) throw new IllegalArgumentException("该子模型未获服务器授权");
        return model;
    }
    public static String mode(){return config.mode;}
    public static void sendPolicy(ServerPlayer p){JsonObject policy=publicPolicy(p);policy.addProperty("action","api_policy");if(!configError.isBlank()&&canManage(p))policy.addProperty("error",configError);send(p,policy);}
    private static void send(ServerPlayer p,JsonObject packet){
        if(!NetworkManager.canPlayerReceive(p,Wire.Down.TYPE))return;
        String id=packet.has("call")?packet.get("call").getAsString():UUID.randomUUID().toString();
        List<String> parts;
        try{parts=PacketChunks.encode(packet.toString(),id);}
        catch(IllegalArgumentException tooLarge){JsonObject small=new JsonObject();small.addProperty("action","api_result");small.addProperty("call",id);small.addProperty("status","rejected");small.addProperty("reason","共享API响应超过8MiB，已停止传输；不要自动重试");parts=List.of(small.toString());}
        try{for(String part:parts)NetworkManager.sendToPlayer(p,new Wire.Down(part));}
        catch(Exception e){/* A disconnected client must not receive another player's result. */}
    }
    private static void reply(ServerPlayer p,String call,JsonObject body){JsonObject o=new JsonObject();o.addProperty("action","api_result");o.addProperty("call",call);o.addProperty("status","completed");o.add("result",body);send(p,o);}
    private static void reject(ServerPlayer p,String call,String reason){JsonObject o=new JsonObject();o.addProperty("action","api_result");o.addProperty("call",call);o.addProperty("status","rejected");o.addProperty("reason",reason);send(p,o);}
    private static void cancelAll(String reason){var old=new ArrayList<>(pending.values());pending.clear();gate.clear();for(Pending p:old){p.future.cancel(true);reject(p.player,p.call,reason);}}
    private static void cancelSlot(SharedApiRequests.Slot slot) {
        var old=pending.remove(slot);
        if (old!=null) {
            gate.finish(slot,old.call);
            old.future.cancel(true);
            reject(old.player,old.call,"模型任务已取消");
        }
    }
    static void cancelChild(ServerPlayer p,UUID id) { cancelSlot(new SharedApiRequests.Slot(p.getUUID(),id)); }
    public static void cancel(ServerPlayer p){
        for(var slot:List.copyOf(pending.keySet())) if(slot.player().equals(p.getUUID())) cancelSlot(slot);
    }
    public static void leave(ServerPlayer p){cancel(p);gate.leave(p.getUUID());}
    /** Called after packet reassembly, before normal tool receipts/history. */
    public static boolean receive(ServerPlayer player,JsonObject packet){
        String action=packet.get("action").getAsString();if(!action.startsWith("api_"))return false;
        String call=packet.has("call")?packet.get("call").getAsString():"";
        if(!call.matches("[a-zA-Z0-9-]{1,64}"))return true;
        try{
            switch(action){
                case "api_policy" -> {JsonObject o=publicPolicy(player);o.addProperty("config_error",canManage(player)?configError:"");reply(player,call,o);}
                case "api_config" -> {
                    if(!canManage(player)){reject(player,call,"只有存档所有者或服务器管理员能修改API策略");break;}
                    if(!revision.equals(packet.get("revision").getAsString())){reject(player,call,"服务器设置已改变，请刷新后保存");break;}
                    ServerApiConfig next=config.updated(packet.getAsJsonObject("config"));next.save(path());apply(player.server,next);reply(player,call,publicPolicy(player));
                }
                case "api_station_device" -> reply(player,call,UtilityDevice.control(player,packet));
                case "api_station_panel" -> {
                    net.minecraft.core.BlockPos pos = packet.has("pos") && !packet.get("pos").isJsonNull()
                        ? net.minecraft.core.BlockPos.of(packet.get("pos").getAsLong()) : null;
                    reply(player,call,StationSessions.panel(player,pos,packet.get("command").getAsString(),packet));
                }
                case "api_station_begin" -> {
                    if (packet.has("data_id") && !packet.get("data_id").getAsString().equals(
                            java.util.Objects.toString(SurvivalAccess.dataId(player),""))) {
                        SurvivalAccess.sync(player,false);
                        throw new IllegalArgumentException("工作站的数据模块已切换，请在对应的对话中重新发送");
                    }
                    boolean child = packet.get("child").getAsBoolean();
                    StationSessions.begin(player,UUID.fromString(packet.get("run").getAsString()),stationModel(packet,child),child,
                        packet.has("parent") ? UUID.fromString(packet.get("parent").getAsString()) : null);
                    reply(player,call,new JsonObject());
                }
                case "api_station_end" -> { StationSessions.end(player,UUID.fromString(packet.get("run").getAsString())); reply(player,call,new JsonObject()); }
                case "api_station_check" -> {
                    String denial = SurvivalAccess.denial(player);
                    if (!denial.isEmpty()) throw new IllegalArgumentException(denial);
                    StationSessions.verify(player,UUID.fromString(packet.get("run").getAsString()),stationModel(packet,false),false);
                    if (packet.has("capability") && !packet.get("capability").isJsonNull()) {
                        StationSessions.checkChip(player, StationChip.of(top.goldgom.aibotassist.api.AgentCapability.valueOf(packet.get("capability").getAsString())));
                    } else if (packet.has("tool")) {
                        StationSessions.checkChip(player,StationChip.forTool(packet.get("tool").getAsString()));
                    }
                    reply(player,call,new JsonObject());
                }
                case "api_memory", "api_memory_check" -> reply(player,call,memory(player,packet,config.shared(),revision));
                case "api_cancel" -> {StationSessions.leave(player);cancel(player);reply(player,call,new JsonObject());}
                case "api_completion" -> {
                    String denial = SurvivalAccess.denial(player);
                    if (!denial.isEmpty()) { reject(player,call,denial); break; }
                    if (StationSessions.clustered(player)) {
                        if (!packet.has("run")) { reject(player,call,"模型调用需要预留工作站算力"); break; }
                        if (!packet.has("child") || !packet.get("child").getAsBoolean())
                            StationSessions.verify(player,UUID.fromString(packet.get("run").getAsString()),config.model,false);
                    }
                    completion(player,call,packet);
                }
                default -> reject(player,call,"不支持的服务器API操作");
            }
        }catch(IllegalArgumentException e){reject(player,call,action.startsWith("api_station_") || action.equals("api_completion") || action.startsWith("api_memory") ? e.getMessage() : "API参数无效；共享模式须填写HTTPS地址、模型和API密钥");}
        catch(Exception e){reject(player,call,"服务器API配置或请求失败，请联系管理员；未输出敏感信息");}
        return true;
    }
    static JsonObject memory(ServerPlayer player, JsonObject packet, boolean shared, String revision) throws java.io.IOException {
        boolean sharedArchive = packet.get("action").getAsString().equals("api_memory");
        if (shared != sharedArchive || !revision.equals(packet.has("revision") ? packet.get("revision").getAsString() : ""))
            throw new IllegalArgumentException("登录方式已改变，请重新发送消息");
        String operation = packet.get("operation").getAsString();
        if (!operation.equals("read") && !operation.equals("archive")) throw new IllegalArgumentException("未知记忆操作");
        String denial=SurvivalAccess.denial(player);
        if (!denial.isEmpty()) throw new IllegalArgumentException(denial);
        var run=UUID.fromString(packet.get("run").getAsString());
        StationSessions.requireMain(player,run);
        if (operation.equals("archive") && (BuildService.isBuilding(player) || CommandConsent.waiting(player)))
            throw new IllegalArgumentException("请在施工完成、操作授权已处理后再归档");
        JsonObject result = new JsonObject();
        if (sharedArchive) {
            var root = player.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
            result = TaskMemory.handle(root,player.getUUID(),run,packet);
        }
        return result;
    }
    private static void completion(ServerPlayer player,String call,JsonObject packet){
        if(!config.shared()){reject(player,call,"服务器使用独立API模式，请在客户端配置自己的API");return;}
        if(!revision.equals(packet.get("revision").getAsString())){reject(player,call,"API策略已改变，请重新同步设置");return;}
        // Validate before admission. Only the authenticated packet sender owns the call.
        boolean child=packet.has("child") && packet.get("child").getAsBoolean();
        UUID childId=child ? UUID.fromString(packet.get("run").getAsString()) : null;
        var slot=new SharedApiRequests.Slot(player.getUUID(),childId);
        var reserved=child ? StationSessions.child(player,childId) : null;
        JsonObject input=packet.getAsJsonObject("body");
        SharedModelHttp.body(config,input);
        var admission=gate.start(slot,call,System.currentTimeMillis(),config.maxConcurrent,config.playerIntervalSeconds*1000);
        if(admission!=SharedApiRequests.Admission.ACCEPTED){reject(player,call,switch(admission){case DUPLICATE->"重复请求已阻止，不会再次扣费";case BUSY->"你已有共享API请求正在处理";case FULL->"共享API并发已满，请稍后发送";default->"共享API请求过于频繁，请稍后发送";});return;}
        CompletableFuture<JsonObject> future;
        try{future=child ? SharedModelHttp.childRequest(config,input,reserved.model()) : SharedModelHttp.request(config,input);}catch(Exception e){gate.finish(slot,call);reject(player,call,"共享API请求无法发起，请联系管理员");return;}
        Pending work=new Pending(player,call,revision,future);pending.put(slot,work);
        future.whenComplete((result,error)->player.server.execute(()->{
            if(pending.get(slot)!=work||!gate.active(slot,call))return;
            pending.remove(slot);gate.finish(slot,call);
            if(player.server.getPlayerList().getPlayer(player.getUUID())!=player||!revision.equals(work.revision))return;
            if(error==null)reply(player,call,result);
            else{Throwable cause=error;while(cause instanceof CompletionException&&cause.getCause()!=null)cause=cause.getCause();reject(player,call,cause instanceof SharedModelHttp.Failure?cause.getMessage():"共享API连接超时或失败，请联系管理员；未自动重试");}
        }));
    }
}

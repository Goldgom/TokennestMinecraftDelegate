package top.goldgom.aibotassist.client;

import com.google.gson.*;
import dev.architectury.networking.NetworkManager;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import top.goldgom.aibotassist.*;

/** World-bound server policy and model RPC. Shared credentials never enter this class or Pi. */
public final class ClientServerApi {
    private static final int MODEL_REQUEST_TIMEOUT_SECONDS=3600;
    public record Policy(boolean known,String mode,String model,String revision,boolean canManage,boolean ready) {
        public boolean shared(){return known && mode.equals("shared");}
        boolean showOwnerPrivacyNotice(boolean remoteServer){return remoteServer && shared();}
    }
    private record Pending(String action,CompletableFuture<JsonObject> future){}
    static volatile JsonObject extensions=new JsonObject();
    static volatile boolean stationProtocol;
    static volatile boolean supportsDelegation;
    static volatile boolean supportsMemory;
    static volatile List<String> sharedModels=List.of();
    private static String worldId="";
    public static String worldId(){return worldId;}
    private static volatile Policy policy=new Policy(false,"independent","","",false,false);
    private static final Map<String,Pending> pending=new ConcurrentHashMap<>();
    private static final PacketChunks downloads=new PacketChunks();
    private static final UUID DOWNLOAD_ID=UUID.randomUUID();
    private ClientServerApi(){}
    public static Policy policy(){return policy;}
    public static boolean serverPresent(){return NetworkManager.canServerReceive(Wire.Up.TYPE);}
    public static boolean shared(){return serverPresent()&&policy.shared();}
    public static void reset(){stationProtocol=false;supportsDelegation=false;supportsMemory=false;sharedModels=List.of();extensions=new JsonObject();worldId="";policy=new Policy(false,"independent","","",false,false);downloads.clear();pending.values().forEach(p->p.future.completeExceptionally(new InterruptedException()));pending.clear();}
    public static CompletableFuture<JsonObject> refresh(){
        if(!serverPresent())return CompletableFuture.failedFuture(new Failure("服务器未安装此模组，使用个人API配置"));
        return request("api_policy",new JsonObject());
    }
    public static boolean receive(JsonObject packet){
        String action=packet.has("action")?packet.get("action").getAsString():"";
        if(action.equals("fragment")){
            if(!packet.has("id")||!pending.containsKey(packet.get("id").getAsString()))return true;
            try{String complete=downloads.accept(DOWNLOAD_ID,packet,System.currentTimeMillis());if(complete!=null)receive(JsonParser.parseString(complete).getAsJsonObject());}
            catch(IllegalArgumentException e){pending.values().forEach(p->p.future.completeExceptionally(new Failure("服务器API响应分包无效；未自动重试")));pending.clear();}return true;
        }
        if(action.equals("api_policy")){apply(packet);return true;}
        if(!action.equals("api_result"))return false;
        Pending waiting=pending.remove(packet.get("call").getAsString());if(waiting==null)return true;
        if(!packet.get("status").getAsString().equals("completed"))waiting.future.completeExceptionally(new Failure(packet.has("reason")?packet.get("reason").getAsString():"服务器API请求失败"));
        else{
            JsonObject result=packet.getAsJsonObject("result");if(waiting.action.equals("api_policy")||waiting.action.equals("api_config"))apply(result);waiting.future.complete(result);
        }
        return true;
    }
    private static void apply(JsonObject o){
        stationProtocol=o.has("station_protocol") && o.get("station_protocol").getAsInt()>=1;
        supportsDelegation=stationProtocol && o.get("station_protocol").getAsInt()>=2;
        supportsMemory=stationProtocol && o.get("station_protocol").getAsInt()>=3;
        sharedModels=o.has("subagent_models") ? o.getAsJsonArray("subagent_models").asList().stream().map(JsonElement::getAsString).toList() : List.of(o.get("model").getAsString());
        extensions=o.has("extensions") && o.get("extensions").isJsonObject()?o.getAsJsonObject("extensions"):new JsonObject();
        worldId=o.has("world_id")?o.get("world_id").getAsString():"";
        Policy old=policy;policy=new Policy(true,o.get("mode").getAsString(),o.get("model").getAsString(),o.get("revision").getAsString(),o.get("can_manage").getAsBoolean(),o.has("ready")&&o.get("ready").getAsBoolean());
        var mc=Minecraft.getInstance();
        bindProfile(o);

        if (old.shared()!=policy.shared() && mc.screen instanceof AgentChatScreen screen) screen.loginModeChanged();
        if (!old.shared() && policy.showOwnerPrivacyNotice(mc.getSingleplayerServer()==null) && mc.player!=null)
            mc.player.sendSystemMessage(AgentUi.tr("chat.memory_privacy"));
        if(!old.known||old.shared()!=policy.shared())ClientMod.applyServerApiMode(policy.shared());
        if(old.known&&!old.revision.equals(policy.revision)&&ClientMod.isBusy())ClientMod.cancelAgent();
    }
    static void bindProfile(JsonObject packet) {
        if (!policy.known()) return;
        String id=packet.has("data_id") ? packet.get("data_id").getAsString() : null;
        String defaultId=packet.has("default_data_id") ? packet.get("default_data_id").getAsString() : "";
        ClientSessions.bind(worldId,policy.shared(),id,defaultId);
    }
    public static CompletableFuture<JsonObject> configure(JsonObject settings,String revision){JsonObject o=new JsonObject();o.addProperty("revision",revision);o.add("config",settings);return request("api_config",o);}
    static CompletableFuture<JsonObject> memory(boolean shared, JsonObject packet) {
        return request(shared ? "api_memory" : "api_memory_check",packet);
    }
    static CompletableFuture<JsonObject> station(String action, JsonObject args) { return request("api_station_" + action,args); }
    public static JsonObject turn(String revision,JsonArray messages,JsonArray tools)throws Exception{
        return turn(revision,messages,tools,null,false);
    }
    static JsonObject turn(String revision,JsonArray messages,JsonArray tools,String run,boolean child)throws Exception{
        if(!policy.shared()||!policy.revision.equals(revision))throw new Failure("服务器API策略已改变，请重新发送消息");
        JsonObject body=new JsonObject();body.add("messages",messages);body.add("tools",tools);JsonObject o=new JsonObject();o.addProperty("revision",revision);o.add("body",body);
        if (run != null) { o.addProperty("run",run); o.addProperty("child",child); }
        return request("api_completion",o).get(MODEL_REQUEST_TIMEOUT_SECONDS,TimeUnit.SECONDS);
    }
    public static void cancelModels(){
        pending.entrySet().removeIf(e->{if(e.getValue().action.equals("api_completion")){e.getValue().future.completeExceptionally(new InterruptedException());return true;}return false;});
        downloads.clear();
        if(serverPresent())request("api_cancel",new JsonObject());
    }
    private static CompletableFuture<JsonObject> request(String action,JsonObject args){
        Minecraft mc=Minecraft.getInstance();var connection=mc.getConnection();var level=mc.level;String id=UUID.randomUUID().toString();
        JsonObject packet=args.deepCopy();packet.addProperty("action",action);packet.addProperty("call",id);List<String> parts;
        try{parts=PacketChunks.encode(packet.toString(),id);}catch(Exception e){return CompletableFuture.failedFuture(new Failure("服务器API消息超过传输上限"));}
        CompletableFuture<JsonObject> future=new CompletableFuture<>();pending.put(id,new Pending(action,future));
        future.orTimeout(action.equals("api_completion")?MODEL_REQUEST_TIMEOUT_SECONDS:8,TimeUnit.SECONDS).whenComplete((v,e)->pending.remove(id));
        mc.execute(()->{
            if(future.isDone())return;
            if(mc.getConnection()!=connection||mc.level!=level||!serverPresent()){future.completeExceptionally(new InterruptedException());return;}
            if (action.startsWith("api_memory") || action.equals("api_completion")) {
                boolean sharedRequest = !action.equals("api_memory_check");
                if (policy.shared()!=sharedRequest || !policy.revision.equals(args.get("revision").getAsString())) {
                    future.completeExceptionally(new Failure("登录方式已改变，请重新发送消息"));return;
                }
            }
            try{for(String part:parts)NetworkManager.sendToServer(new Wire.Up(part));}catch(Exception e){future.completeExceptionally(new Failure("服务器API请求发送失败"));}
        });return future;
    }
    public static final class Failure extends Exception{public Failure(String reason){super(reason);}}
}

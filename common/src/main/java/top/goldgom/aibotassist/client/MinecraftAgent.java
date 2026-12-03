package top.goldgom.aibotassist.client;

import com.google.gson.*;
import top.goldgom.aibotassist.*;
import top.goldgom.aibotassist.api.AgentCapability;
import java.util.function.*;

/** Tool schemas exposed exclusively to the Pi runtime. */
public final class MinecraftAgent {
    @FunctionalInterface public interface Transport { JsonObject request(String tool, JsonObject args) throws Exception; }
    private MinecraftAgent() {}
    private static JsonObject message(String role,String text) {
        JsonObject m=new JsonObject();m.addProperty("role",role);m.addProperty("content",text);return m;
    }
    public static JsonArray tools() {
        JsonArray tools=new JsonArray();
        JsonObject observe=new JsonObject();observe.addProperty("type","object");observe.add("properties",new JsonObject());observe.addProperty("additionalProperties",false);
        StationChip.registerTool("observe_world", AgentCapability.PERCEPTION);
        add(tools,"observe_world","读取当前模式、库存、朝向、脚下真实地表高度ground_y及附近地形。返回固定建筑origin的绝对坐标与相对地面高差ground_offset_y；本次请求后续观察复用原点/朝向，坐标相对该原点，执行用本次观察token。",observe);
        add(tools,"execute_task","按观察token提交任务。建造由无人机抵达各施工点后执行，返回running时须用get_task_status查询至终态。支持volumes盒体/椭球生成大规模3D或成排结构，也支持blocks逐块精细放置；方块状态直接写在block字符串方括号内（如 minecraft:repeater[facing=west,delay=2]）或state字段，并支持受控NBT。服务器自动分批执行并保持固定原点。若返回partial_possible必须重新观察后再调整。",AgentToolCatalog.planParametersSchema());
        AgentToolCatalog.append(tools);
        return tools;
    }
    private static void add(JsonArray a,String name,String desc,JsonObject schema) {
        JsonObject f=new JsonObject();f.addProperty("name",name);f.addProperty("description",desc);f.add("parameters",schema);
        JsonObject t=new JsonObject();t.addProperty("type","function");t.add("function",f);a.add(t);
    }
}

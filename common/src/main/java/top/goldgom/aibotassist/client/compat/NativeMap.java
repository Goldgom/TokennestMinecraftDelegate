package top.goldgom.aibotassist.client.compat;

import com.google.gson.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import top.goldgom.aibotassist.AdvancedTools;
import top.goldgom.aibotassist.api.AgentCapability;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import static top.goldgom.aibotassist.client.compat.MapTerrain.SIZE;

/** Map snapshots and native personal waypoints, scoped to one player world and dimension. */
public final class NativeMap {
    public static void register(String id,AgentClientExtensions.Builder b) {
        b.card("map",new TerrainMapCard(id));
        b.operation("show",AgentCapability.VISION,"Show a north-up minimap in chat. Add labeled temporary annotations for places relevant to the player.",
            "{x?,z?,step?,annotations?:[{x,z,label}]} Absolute world coordinates in the current dimension. Up to 8 labels. Defaults to nearby terrain (1 block/pixel) or fits the annotations.",a->show(id,a));
        b.operation("waypoints",AgentCapability.PERCEPTION,"List, add, rename or remove personal waypoints. Xaero also supports move to an existing set.",
                "{action:list|add|rename|remove|move, sort?:distance|name, filter?, offset?, scope?, id?, name?, x?,y?,z?, group?}. List returns scope and IDs; all changes require scope.",a->waypoints(id,a));
        b.skill("navigation",AgentCapability.PERCEPTION,"地图与路径点","显示附近地形，标记地点，整理当前维度的路径点。",
            List.of("地图","路线","标点","路径点","路标","map","waypoint","navigate"),
            "先 list_extensions 确认可用的地图模组。用 "+id+":show 将带坐标的真实地形快照直接发到聊天。说明位置时给 show 传 annotations 数组，每项填绝对 x、z 和 label。标注只留在这张图；玩家明确要长期保存时再添加路径点。点卡片可放大。查询路径点时用该模组的 waypoints list，核对维度、scope、名称和 id。按距离或名称排序，可按名称和分组筛选。玩家要求记录新地点时传 add、绝对坐标与名称；编辑既有点须用最近查询返回的 id 和 scope。单独使用 Xaero World Map 时，坐标保存在当前世界的聊天地图。");
    }
    public static void showLocal(String preferred) throws Exception {
        for(String id:preferred.isBlank()?List.of("journeymap","xaerominimap","xaeroworldmap"):List.of(preferred)){
            var ext=AgentClientExtensions.active(id);
            if(ext==null)continue;
            var op=ext.operations().get(id+":show");
            if(op!=null){var result=op.handler().execute(new JsonObject());if("rejected".equals(str(result,"status","")))throw new IllegalArgumentException();return;}
        }
        throw new IllegalStateException("no_map");
    }
    private static String str(JsonObject a,String k,String fallback){return a.has(k)?a.get(k).getAsString():fallback;}
    private static int integer(JsonObject a,String k,int fallback,int min,int max){
        int n=a.has(k)?a.get(k).getAsBigDecimal().intValueExact():fallback;
        if(n<min || n>max)throw new IllegalArgumentException("invalid_"+k);return n;
    }
    private static List<MapWaypointStore.Point> sorted(MapWaypointStore store,BlockPos origin,String sort,String filter){
        Comparator<MapWaypointStore.Point> order=sort.equals("name")?Comparator.comparing(MapWaypointStore.Point::name,String.CASE_INSENSITIVE_ORDER):
            Comparator.comparingDouble(p->p.pos().distSqr(origin));
        String query=filter.toLowerCase(Locale.ROOT);
        return store.points.stream().filter(p->(p.name()+" "+p.group()).toLowerCase(Locale.ROOT).contains(query))
            .sorted(order.thenComparing(MapWaypointStore.Point::id)).toList();
    }
    static JsonObject waypoints(String provider,JsonObject args) throws Exception {
        if(provider.equals("xaeroworldmap") && AgentClientExtensions.builtinActive("xaerominimap"))provider="xaerominimap";
        var mc=Minecraft.getInstance();var store=new MapWaypointStore(provider);
        String action=str(args,"action","list");JsonObject out=AdvancedTools.ok();
        out.addProperty("scope",store.scope);out.addProperty("dimension",mc.level.dimension().location().toString());
        if(action.equals("list")){
            var ordered=sorted(store,mc.player.blockPosition(),str(args,"sort","distance"),str(args,"filter",""));
            int offset=integer(args,"offset",0,0,Integer.MAX_VALUE);
            var rows=new JsonArray();
            ordered.stream().skip(offset).limit(48).forEach(p->{
                var v=new JsonObject();v.addProperty("id",p.id());v.addProperty("name",p.name());v.addProperty("group",p.group());
                v.addProperty("x",p.pos().getX());v.addProperty("y",p.pos().getY());v.addProperty("z",p.pos().getZ());v.addProperty("editable",p.editable());rows.add(v);
            });
            out.add("waypoints",rows);out.addProperty("total",ordered.size());out.addProperty("next_offset",Math.min((long)offset+rows.size(),ordered.size()));return out;
        }
        if(!store.scope.equals(str(args,"scope","")))return AdvancedTools.error("map_scope_changed_list_again");
        if(!Set.of("add","rename","remove","move").contains(action))return AdvancedTools.error("invalid_waypoint_action");
        String name=str(args,"name","").strip();
        if((action.equals("add") || action.equals("rename")) && (name.isEmpty() || name.length()>48 || name.chars().anyMatch(Character::isISOControl)))
            return AdvancedTools.error("invalid_waypoint_name");
        var pos=mc.player.blockPosition();
        if(action.equals("add")){
            if(!args.has("x") || !args.has("y") || !args.has("z"))return AdvancedTools.error("coordinates_required");
            pos=new BlockPos(integer(args,"x",0,-30000000,30000000),integer(args,"y",0,mc.level.getMinBuildHeight(),mc.level.getMaxBuildHeight()-1),integer(args,"z",0,-30000000,30000000));
            for(var existing:store.points)if(existing.name().equals(name) && existing.pos().equals(pos)){
                out.addProperty("existing_id",existing.id());return out;
            }
        }
        store.change(action,str(args,"id",""),name,pos,str(args,"group",""));return out;
    }
    private static JsonObject show(String id,JsonObject args) throws Exception {
        var mc=Minecraft.getInstance();var player=mc.player.blockPosition();
        var view=MapCoverage.forRequest(args,player.getX(),player.getZ());
        int x=view.x(), z=view.z(), step=view.step();
        String markerOwner=id.equals("xaeroworldmap") && AgentClientExtensions.builtinActive("xaerominimap")?"xaerominimap":id;
        var store=new MapWaypointStore(markerOwner);
        var terrain=MapTerrain.sample(mc.level,id,x,z,step);
        JsonObject data=new JsonObject();data.addProperty("scope",store.scope);data.addProperty("markers_mod",markerOwner);
        data.addProperty("dimension",mc.level.dimension().location().toString());data.addProperty("x",x);data.addProperty("z",z);
        data.addProperty("player_x",player.getX());data.addProperty("player_z",player.getZ());data.addProperty("step",step);
        if(id.equals("journeymap") && step<=2)data.addProperty("tile_request",true);
        data.addProperty("native_pixels",terrain.nativeSamples());top.goldgom.aibotassist.client.MapCardImages.save(data,terrain.colors());
        JsonArray marks=new JsonArray();
        for(var label:view.annotations()){
            var mark=new JsonObject();mark.addProperty("ai",true);mark.addProperty("name",label.name());
            mark.addProperty("x",label.x());mark.addProperty("z",label.z());marks.add(mark);
        }
        int annotated=marks.size();
        for(var p:sorted(store,new BlockPos(x,player.getY(),z),"distance","")){
            int dx=Math.floorDiv(p.pos().getX()-x,step)+SIZE/2,dz=Math.floorDiv(p.pos().getZ()-z,step)+SIZE/2;
            if(dx<0 || dz<0 || dx>=SIZE || dz>=SIZE)continue;
            var entry=new JsonObject();entry.addProperty("x",p.pos().getX());entry.addProperty("z",p.pos().getZ());
            String name=p.name().replace("`","'").replaceAll("\\p{Cntrl}"," ");
            entry.addProperty("name",name.substring(0,Math.min(32,name.length())));marks.add(entry);
            if(marks.size()-annotated==12)break;
        }
        data.addProperty("loaded_pixels",terrain.loadedSamples());data.add("marks",marks);AgentClientExtensions.postCard(id+":map",data);
        boolean requested=false;
        if(data.has("tile_request")){
            var level=mc.level;var connection=mc.getConnection();
            String world=top.goldgom.aibotassist.client.ClientSessions.worldScope();
            requested=MapTerrain.requestJourneyTile(level,view,terrain.colors(),colors->{
                if(mc.level!=level || mc.getConnection()!=connection || !world.equals(top.goldgom.aibotassist.client.ClientSessions.worldScope())
                    || !AgentClientExtensions.builtinActive(id))return;
                try { top.goldgom.aibotassist.client.MapCardImages.save(data,colors); }
                catch(Exception error){org.slf4j.LoggerFactory.getLogger("aibotassist").warn("Could not save JourneyMap tile",error);}
            });
        }
        var ok=AdvancedTools.ok();ok.addProperty("posted_to_chat",true);ok.addProperty("requested_native_tile",requested);ok.addProperty("scope",store.scope);
        ok.addProperty("native_pixels",terrain.nativeSamples());ok.addProperty("loaded_pixels",terrain.loadedSamples());ok.addProperty("markers",marks.size());ok.addProperty("annotations",annotated);ok.addProperty("x",x);ok.addProperty("z",z);ok.addProperty("step",step);return ok;
    }
    private NativeMap() {}
}

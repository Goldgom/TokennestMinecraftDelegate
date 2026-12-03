package top.goldgom.aibotassist.client.compat;

import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import top.goldgom.aibotassist.client.ClientSessions;
import top.goldgom.aibotassist.client.WorldMapPins;

/** Each instance is bound to the current native world. No waypoint files are opened directly. */
final class MapWaypointStore {
    record Point(String id,String name,String group,BlockPos pos,boolean editable,Object handle,Object set) {}
    final String provider, scope;
    final Object store;
    final List<Point> points=new ArrayList<>();
    private static final String JM="journeymap.common.waypoint.", XA="xaero.common.minimap.waypoints.";
    static Object call(Object target,String method,Object... args) throws ReflectiveOperationException {
        Class<?>[] types=new Class<?>[args.length/2];Object[] values=new Object[types.length];
        for(int i=0;i<types.length;i++){types[i]=(Class<?>)args[i*2];values[i]=args[i*2+1];}
        boolean stat=target instanceof Class<?>;
        return (stat?(Class<?>)target:target.getClass()).getMethod(method,types).invoke(stat?null:target,values);
    }
    static Object field(String type,String name) throws ReflectiveOperationException {
        return Class.forName(type).getField(name).get(null);
    }
    static String fingerprint(String value){return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();}
    MapWaypointStore(String provider) throws Exception {
        this.provider=provider;
        var level=Objects.requireNonNull(Minecraft.getInstance().level);
        String world=ClientSessions.worldScope();
        if(world.isBlank()) throw new IllegalStateException("world_not_ready");
        String subworld="";
        if(provider.equals("journeymap")){
            store=call(Class.forName(JM+"WaypointStore"),"getInstance");
            var active=call(store,"getActiveScope");
            if(active!=null && !active.equals(call(Class.forName(JM+"WaypointScope"),"self")))throw new IllegalStateException("select_personal_waypoints");
            subworld=String.valueOf(call(Class.forName("journeymap.client.io.FileHandler"),"getWaypointDir"));
            for(var point:(Iterable<?>)call(store,"getAll")){
                if(!((Collection<?>)call(point,"getDimensions")).contains(level.dimension().location().toString()))continue;
                String id=(String)call(point,"getGuid"),owner=(String)call(point,"getModId");
                boolean editable=!("".equals(id) || (boolean)call(store,"isGlobalOverlayWaypoint",String.class,id)) &&
                    (owner==null || owner.isEmpty() || Set.of("journeymap","aibotassist").contains(owner));
                points.add(new Point(id,(String)call(point,"getName"),Objects.toString(call(point,"getGroupId"),""),(BlockPos)call(point,"getBlockPos"),editable,point,null));
            }
        }else if(provider.equals("xaerominimap")){
            Object session=call(Class.forName("xaero.common.XaeroMinimapSession"),"getCurrentSession");
            store=call(call(session,"getWaypointsManager"),"getCurrentWorld");
            if(!level.dimension().equals(call(store,"getDimId")))throw new IllegalStateException("select_current_dimension");
            subworld=call(store,"getFullPath").toString();
            for(Object set:(Iterable<?>)call(store,"getIterableWaypointSets")){
                String group=(String)call(set,"getName");
                for(Object p:(Iterable<?>)call(set,"getWaypoints")){
                    var pos=new BlockPos((int)call(p,"getX"),(int)call(p,"getY"),(int)call(p,"getZ"));
                    String name=(String)call(p,"getName"),id=fingerprint(group+"\n"+pos+"\n"+name);
                    boolean edit=!(boolean)call(p,"isServerWaypoint") && !(boolean)call(p,"isThirdParty");
                    points.add(new Point(id,name,group,pos,edit,p,set));
                }
            }
        }else if(provider.equals("xaeroworldmap")){
            Object session=call(Class.forName("xaero.map.WorldMapSession"),"getCurrentSession");
            Object processor=call(session,"getMapProcessor");
            if(call(processor,"getWorld")!=level || !level.dimension().equals(call(call(processor,"getMapWorld"),"getCurrentDimensionId")))
                throw new IllegalStateException("select_current_dimension");
            subworld=Objects.toString(call(processor,"getCurrentMWId"),"");
            scope=fingerprint(world+"|"+level.dimension().location()+"|"+provider+"|"+subworld);
            var saved=new WorldMapPins(scope);
            store=saved;
            for(var p:saved.all())points.add(new Point(p.id(),p.name(),"",new BlockPos(p.x(),p.y(),p.z()),true,null,null));
            return;
        }
        else throw new IllegalArgumentException("unknown_map");
        scope=fingerprint(world+"|"+level.dimension().location()+"|"+provider+"|"+subworld);
    }
    private static void saveXaero(Object world) throws ReflectiveOperationException {
        Object minimap=field("xaero.hud.minimap.BuiltInHudModules","MINIMAP");
        Object io=call(call(minimap,"getCurrentSession"),"getWorldManagerIO");
        call(io,"saveWorld",Class.forName("xaero.hud.minimap.world.MinimapWorld"),world);
    }
    void change(String action,String id,String name,BlockPos pos,String group) throws Exception {
        if(store instanceof WorldMapPins pins){pins.change(action,id,name,pos);return;}
        Point selected=null;
        if(!action.equals("add")){
            var matches=points.stream().filter(p->p.id().equals(id)).toList();
            if(matches.size()!=1 || !matches.getFirst().editable())throw new IllegalArgumentException("waypoint_changed_or_read_only");
            selected=matches.getFirst();
        }
        if(provider.equals("journeymap")){
            var type=Class.forName("journeymap.client.waypoint.ClientWaypointImpl");
            var scopeType=Class.forName(JM+"WaypointScope");Object self=call(scopeType,"self");
            Object waypoint;
            if(action.equals("add")){
                var factory=Class.forName("journeymap.api.v2.common.waypoint.WaypointFactory");
                waypoint=call(factory,"createClientWaypoint",String.class,"journeymap",BlockPos.class,pos,String.class,name,
                    ResourceKey.class,Minecraft.getInstance().level.dimension(),boolean.class,true);
            }else{
                waypoint=selected.handle();
                if(action.equals("remove")){call(store,"remove",type,waypoint,boolean.class,true,scopeType,self);return;}
                if(!action.equals("rename"))throw new IllegalArgumentException("unsupported_action");
                call(waypoint,"setName",String.class,name);
            }
            try {
                if(!(boolean)call(store,"save",type,waypoint,boolean.class,true,scopeType,self))throw new IllegalStateException("waypoint_save_failed");
            } catch(ReflectiveOperationException | RuntimeException failure) {
                if(selected!=null)call(waypoint,"setName",String.class,selected.name());
                throw failure;
            }
        }else{
            var type=Class.forName(XA+"Waypoint");
            Object set=selected==null?call(store,"getCurrentWaypointSet"):selected.set();
            Object point=selected==null?type.getConstructor(int.class,int.class,int.class,String.class,String.class,int.class)
                .newInstance(pos.getX(),pos.getY(),pos.getZ(),name,name.substring(0,name.offsetByCodePoints(0,1)),10):selected.handle();
            Object destination=null;
            if(action.equals("move")){
                destination=call(store,"getWaypointSet",String.class,group);
                if(destination==null)throw new IllegalArgumentException("unknown_waypoint_set");
                if(destination==set)return;
            }
            switch(action){
                case "add" -> call(set,"add",type,point);
                case "remove" -> call(set,"remove",type,point);
                case "rename" -> call(point,"setName",String.class,name);
                case "move" -> {call(set,"remove",type,point);call(destination,"add",type,point);}
                default -> throw new IllegalArgumentException("unsupported_action");
            }
            try {saveXaero(store);}
            catch(ReflectiveOperationException failure){
                switch(action){
                    case "add" -> call(set,"remove",type,point);
                    case "remove" -> call(set,"add",type,point);
                    case "rename" -> call(point,"setName",String.class,selected.name());
                    case "move" -> {call(destination,"remove",type,point);call(set,"add",type,point);}
                }
                throw failure;
            }
        }
    }
}

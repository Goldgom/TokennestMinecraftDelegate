package top.goldgom.aibotassist.client;

import com.google.gson.*;
import dev.architectury.platform.Platform;
import java.util.*;
import net.minecraft.core.BlockPos;

/** Chat-map pins when Xaero's World Map is installed without its waypoint companion. */
public final class WorldMapPins {
    public record Pin(String id,String name,int x,int y,int z) {}
    private static final LocalCredentials files=new LocalCredentials(Platform.getConfigFolder().resolve("aibotassist/map-pins"));
    private static final int MAX_BYTES=512*1024;
    private final String key;
    private final List<Pin> pins;
    public WorldMapPins(String scope)throws Exception {
        key=LocalCredentials.scope("map-pins\n"+scope);
        String data=files.loadPayload(key,MAX_BYTES);
        pins=data==null?new ArrayList<>():new ArrayList<>(List.of(new Gson().fromJson(data,Pin[].class)));
    }
    public List<Pin> all(){return List.copyOf(pins);}
    public void change(String operation,String id,String name,BlockPos pos)throws Exception{
        var next=new ArrayList<>(pins);
        if(operation.equals("add")){
            if(next.size()>=2048)throw new IllegalArgumentException("waypoint_limit");
            next.add(new Pin(UUID.randomUUID().toString(),name,pos.getX(),pos.getY(),pos.getZ()));
        }else{
            Pin pin=next.stream().filter(p->p.id().equals(id)).findFirst().orElseThrow();
            if(operation.equals("remove"))next.remove(pin);
            else if(operation.equals("rename"))next.set(next.indexOf(pin),new Pin(id,name,pin.x(),pin.y(),pin.z()));
            else throw new IllegalArgumentException("unsupported_action");
        }
        files.savePayload(key,new Gson().toJson(next),MAX_BYTES);
        pins.clear();pins.addAll(next);
    }
}

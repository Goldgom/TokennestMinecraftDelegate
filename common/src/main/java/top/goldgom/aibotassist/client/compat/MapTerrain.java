package top.goldgom.aibotassist.client.compat;

import com.mojang.blaze3d.platform.NativeImage;
import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import static top.goldgom.aibotassist.client.compat.MapWaypointStore.*;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;

final class MapTerrain {
    static final int SIZE=top.goldgom.aibotassist.client.MapCardImages.SIZE;
    interface Pixels { int rgb(int x,int z) throws ReflectiveOperationException; }
    record Snapshot(int[] colors, int nativeSamples, int loadedSamples) {}
    static Snapshot sample(ClientLevel level,String provider,int cx,int cz,int step) {
        int[] colors=new int[SIZE*SIZE];
        int count=0;
        var sources=provider.equals("journeymap")?List.of(provider):provider.equals("xaerominimap")
            ?List.of("xaerominimap","xaeroworldmap"):List.of("xaeroworldmap","xaerominimap");
        for(String source:sources) {
            if(!AgentClientExtensions.builtinActive(source) || count==colors.length)continue;
            try {
                Pixels pixels=switch(source){
                    case "journeymap" -> journey(level);
                    case "xaeroworldmap" -> xaeroWorld(level,step);
                    default -> xaeroMini(level);
                };
                if(pixels==null)continue;
                for(int row=0;row<SIZE;row++) for(int col=0;col<SIZE;col++){
                    int i=row*SIZE+col;
                    if(colors[i]!=0)continue;
                    int rgb=pixels.rgb(cx+(col-SIZE/2)*step,cz+(row-SIZE/2)*step);
                    if(rgb>=0){ colors[i]=0xff000000|rgb;count++; }
                }
            } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable){
                org.slf4j.LoggerFactory.getLogger("aibotassist").debug("Map image provider unavailable: {}",source,unavailable);
            }
        }
        return new Snapshot(colors,count,0);
    }
    private static long coord(int x,int z){return ((long)x<<32) | (z&0xffffffffL);}
    private static Pixels journey(ClientLevel level) throws ReflectiveOperationException {
        var type=Class.forName("journeymap.client.model.map.MapType");
        Object day=call(type,"day",ResourceKey.class,level.dimension());
        var images=new HashMap<Long,NativeImage>();
        Object cache=field("journeymap.client.model.region.RegionImageCache","INSTANCE");
        for(Object set:(Iterable<?>)call(cache,"getRegionImageSets")){
            Object key=call(set,"getRegionCoord");var cls=key.getClass();
            if(!level.dimension().equals(cls.getField("dimension").get(key)))continue;
            Object holder=call(set,"getExistingHolder",type,day);
            if(holder!=null && call(holder,"getImage") instanceof NativeImage image && image.getWidth()==512 && image.getHeight()==512)
                images.put(coord(cls.getField("regionX").getInt(key),cls.getField("regionZ").getInt(key)),image);
        }
        return (x,z)->{
            var tile=images.get(coord(x>>9,z>>9));if(tile==null)return -1;
            int abgr=tile.getPixelRGBA(x&511,z&511);
            return (abgr>>>24)==0?-1:((abgr&255)<<16)|(abgr&0xff00)|((abgr>>>16)&255);
        };
    }
    private static Pixels xaeroMini(ClientLevel level) throws ReflectiveOperationException {
        var session=call(Class.forName("xaero.common.XaeroMinimapSession"),"getCurrentSession");
        if(session==null)return null;
        var processor=call(session,"getMinimapProcessor");
        if(!level.dimension().equals(call(processor,"getLastMapDimension")))return null;
        Object writer=call(processor,"getMinimapWriter");
        Object[][] chunks=(Object[][])call(writer,"getLoadedBlocks");
        if(chunks==null)return null;
        var tiles=new HashMap<Long,Object>();
        for(var line:chunks)if(line!=null)for(var chunk:line)if(chunk!=null){
            for(int i=0;i<4;i++)for(int j=0;j<4;j++){
                var tile=call(chunk,"getTile",int.class,i,int.class,j);
                if(tile!=null && (boolean)call(tile,"hasTerrain"))
                    tiles.put(coord((int)call(tile,"getX"),(int)call(tile,"getZ")),tile);
            }
        }
        var type=Class.forName("xaero.common.minimap.region.MinimapTile");
        Method red=type.getMethod("getRed",int.class,int.class,int.class),green=type.getMethod("getGreen",int.class,int.class,int.class),
            blue=type.getMethod("getBlue",int.class,int.class,int.class);
        return (x,z)->{
            Object tile=tiles.get(coord(x>>4,z>>4));if(tile==null)return -1;
            int tx=x&15,tz=z&15;
            return (int)red.invoke(tile,0,tx,tz)<<16 | (int)green.invoke(tile,0,tx,tz)<<8 | (int)blue.invoke(tile,0,tx,tz);
        };
    }
    private static Pixels xaeroWorld(ClientLevel level,int step) throws ReflectiveOperationException {
        var session=call(Class.forName("xaero.map.WorldMapSession"),"getCurrentSession");
        if(session==null)return null;
        var processor=call(session,"getMapProcessor");
        if(call(processor,"getWorld")!=level || !level.dimension().equals(call(call(processor,"getMapWorld"),"getCurrentDimensionId")))return null;
        int layer=(int)call(processor,"getCurrentCaveLayer");
        Method getChunk=processor.getClass().getMethod("getMapChunk",int.class,int.class,int.class);
        var configType=Class.forName("xaero.map.region.MapUpdateFastConfig");
        var config=configType.getConstructor(processor.getClass()).newInstance(processor);
        var chunkType=Class.forName("xaero.map.region.MapTileChunk");
        var tint=call(processor,"getWorldBlockTintProvider");
        var overlays=call(processor,"getOverlayManager");
        var shapes=call(processor,"getBlockStateShortShapeCache");
        Method render=chunkType.getMethod("updateBuffers",processor.getClass(),Class.forName("xaero.map.biome.BlockTintProvider"),
            Class.forName("xaero.map.region.OverlayManager"),boolean.class,Class.forName("xaero.map.cache.BlockStateShortShapeCache"),configType);
        int side=Math.ceilDiv(64,step);
        var chunks=new HashMap<Long,int[]>();
        return (x,z)->{
            int rx=x>>6,rz=z>>6;long key=coord(rx,rz);
            if(!chunks.containsKey(key)){
                int[] colors=null;
                var chunk=getChunk.invoke(processor,layer,rx,rz);
                if(chunk!=null && (int)call(chunk,"getLoadState")>=2){
                    var texture=call(chunk,"getLeafTexture");
                    synchronized(call(chunk,"getInRegion")){
                        var buffer=(java.nio.ByteBuffer)call(texture,"getDirectColorBuffer");
                        if(buffer==null || (boolean)call(texture,"isColorBufferCompressed") || (boolean)call(chunk,"getToUpdateBuffers")){
                            render.invoke(chunk,processor,tint,overlays,false,shapes,config);
                            buffer=(java.nio.ByteBuffer)call(texture,"getDirectColorBuffer");
                        }
                        if(buffer!=null && !(boolean)call(texture,"isColorBufferCompressed") && buffer.limit()>=64*64*4){
                            colors=new int[side*side];
                            for(int tz=(z&63)%step;tz<64;tz+=step)for(int tx=(x&63)%step;tx<64;tx+=step){
                                int p=buffer.getInt((tz*64+tx)*4);
                                colors[(tz/step)*side+tx/step]=p==0?-1:((p>>>8&255)<<16)|(p>>>16&255)<<8|(p>>>24);
                            }
                        }
                    }
                }
                chunks.put(key,colors);
            }
            var colors=chunks.get(key);
            return colors==null?-1:colors[((z&63)/step)*side+(x&63)/step];
        };
    }

    /** JourneyMap supplies an owned image asynchronously on the client thread. Its tile API caps an image at 512². */
    static boolean requestJourneyTile(ClientLevel level,MapCoverage view,int[] colors,java.util.function.Consumer<int[]> finished) {
        int coverage=SIZE*view.step();
        if(coverage>480)return false; // Larger overviews sample JourneyMap's native 512-block region images directly.
        int x0=view.x()-coverage/2,z0=view.z()-coverage/2;
        var first=new net.minecraft.world.level.ChunkPos(x0>>4,z0>>4);
        var last=new net.minecraft.world.level.ChunkPos((x0+coverage-1)>>4,(z0+coverage-1)>>4);
        try {
            var api=field("journeymap.api.client.impl.ClientAPI","INSTANCE");
            var mapType=Class.forName("journeymap.api.v2.client.display.Context$MapType");
            Object type=mapType.getField("Day").get(null);
            java.util.function.Consumer<NativeImage> callback=image->{
                if(image==null)return;
                try(image) {
                    if(image.getWidth()!=(last.x-first.x+1)*16 || image.getHeight()!=(last.z-first.z+1)*16)return;
                    int count=0;
                    for(int z=0;z<SIZE;z++)for(int x=0;x<SIZE;x++){
                        int rgba=image.getPixelRGBA((x0&15)+x*view.step(),(z0&15)+z*view.step());
                        if((rgba>>>24)==0)continue;
                        colors[z*SIZE+x]=0xff000000|(rgba&255)<<16|(rgba&0xff00)|(rgba>>>16&255);
                        count++;
                    }
                    if(count>0)finished.accept(colors);
                }
            };
            var chunks=net.minecraft.world.level.ChunkPos.class;
            Class.forName("journeymap.api.v2.client.IClientAPI").getMethod("requestMapTile",String.class,ResourceKey.class,mapType,chunks,chunks,
                Integer.class,int.class,boolean.class,java.util.function.Consumer.class).invoke(api,"aibotassist",level.dimension(),type,first,last,null,1,false,callback);
            return true;
        }catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable){return false;}
    }
    private MapTerrain(){}
}

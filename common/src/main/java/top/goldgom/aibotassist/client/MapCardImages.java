package top.goldgom.aibotassist.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import dev.architectury.platform.Platform;
import java.security.MessageDigest;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** Full-color snapshots belong to the local world history. A portable thumbnail fits in the chat card. */
public final class MapCardImages {
    public static final int SIZE=192;
    private static final int THUMB=32, MAX_RECORD=256*1024;
    private static final LocalCredentials images=new LocalCredentials(Platform.getConfigFolder().resolve("aibotassist/map-cards"));
    private static final LinkedHashMap<String,ResourceLocation> textures=new LinkedHashMap<>(16,.75f,true);

    public static void save(JsonObject card,int[] colors) throws Exception {
        if(colors.length!=SIZE*SIZE)throw new IllegalArgumentException("map size");
        byte[] thumbnail=new byte[THUMB*THUMB];
        try(var image=new NativeImage(SIZE,SIZE,false)) {
            for(int z=0;z<SIZE;z++) for(int x=0;x<SIZE;x++) {
                int argb=colors[z*SIZE+x];
                int rgb=argb==0?unknown(x,z):argb;
                image.setPixelRGBA(x,z,0xff000000|(rgb&255)<<16|(rgb&0xff00)|(rgb>>>16&255));
                if(x%6==3 && z%6==3 && argb!=0)
                    thumbnail[(z/6)*THUMB+x/6]=(byte)Math.max(1,(rgb>>16&224)|(rgb>>11&28)|(rgb>>6&3));
            }
            byte[] png=image.asByteArray();
            String id=card.has("image")?card.get("image").getAsString():card.has("tile_request")
                ?LocalCredentials.scope(UUID.randomUUID().toString()):HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png));
            images.savePayload(key(id),Base64.getEncoder().encodeToString(png),MAX_RECORD);
            var previous=textures.remove(key(id));
            if(previous!=null)Minecraft.getInstance().getTextureManager().release(previous);
            card.addProperty("image",id);
        }
        card.addProperty("size",SIZE);
        card.addProperty("pixels",Base64.getEncoder().encodeToString(thumbnail));
    }
    private static int unknown(int x,int z){return ((x/6+z/6)&1)==0?0x243238:0x28383e;}
    private static String key(String id) {
        String world=ClientSessions.worldScope();
        if(world.isEmpty() || !id.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("invalid map snapshot");
        return LocalCredentials.scope("map-v1/"+world+"/"+id);
    }
    public static ResourceLocation texture(JsonObject card) {
        String preview=card.get("pixels").getAsString();
        boolean modern=card.has("image");
        String id=modern?key(card.get("image").getAsString()):preview;
        var hit=textures.get(id);
        if(hit!=null)return hit;
        NativeImage image=null;
        if(modern) {
            try {
                var encoded=images.loadPayload(id,MAX_RECORD);
                if(encoded!=null) {
                    byte[] png=Base64.getDecoder().decode(encoded);
                    var bytes=java.nio.ByteBuffer.wrap(png);
                    if(png.length>=24 && bytes.getInt(16)==SIZE && bytes.getInt(20)==SIZE) image=NativeImage.read(new java.io.ByteArrayInputStream(png));
                }
            } catch(Exception ignored) { /* The inline thumbnail survives a missing or damaged local archive. */ }
        }
        if(image==null) {
            int side=modern?THUMB:48;
            byte[] pixels=Base64.getDecoder().decode(preview);
            if(pixels.length!=side*side)throw new IllegalArgumentException("invalid map thumbnail");
            image=new NativeImage(side,side,false);
            for(int i=0;i<pixels.length;i++){
                int raw=pixels[i]&255;
                int rgb=raw==0?unknown(i%side,i/side):(raw>>5)*255/7<<16 | (raw>>2&7)*255/7<<8 | (raw&3)*85;
                image.setPixelRGBA(i%side,i/side,0xff000000|(rgb&255)<<16|(rgb&0xff00)|(rgb>>>16&255));
            }
        }
        var manager=Minecraft.getInstance().getTextureManager();
        var texture=new DynamicTexture(image);
        var handle=manager.register("aibotassist_map",texture);
        texture.setFilter(false,false);
        textures.put(id,handle);
        if(textures.size()>12)manager.release(textures.pollFirstEntry().getValue());
        return handle;
    }
    public static void clear() {
        var manager=Minecraft.getInstance().getTextureManager();
        textures.values().forEach(manager::release);
        textures.clear();
    }
    private MapCardImages(){}
}

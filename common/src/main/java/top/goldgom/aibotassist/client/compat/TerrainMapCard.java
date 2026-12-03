package top.goldgom.aibotassist.client.compat;

import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import top.goldgom.aibotassist.client.AgentChatScreen;
import top.goldgom.aibotassist.client.MapCardImages;

final class TerrainMapCard implements AgentClientExtensions.Card {
    static final int GOLD=0xffffce71, TEAL=0xff78eeee, INK=0xff12202b, PAPER=0xffd9eeed;
    final String provider;
    TerrainMapCard(String provider){this.provider=provider;}
    String title(){return switch(provider){case "journeymap"->"JourneyMap";case "xaerominimap"->"Xaero Minimap";default->"Xaero World Map";};}
    static Component tr(String key,Object... args){return Component.translatable("aibotassist.map."+key,args);}
    @Override public int height(){
        return Minecraft.getInstance().screen instanceof AgentChatScreen chat
            ? Math.clamp(chat.availableCardHeight(),76,124) : 124;
    }
    static int samples(JsonObject d){return d.has("size")?MapCardImages.SIZE:48;}
    static int markCoordinate(JsonObject d,JsonObject mark,String axis){
        int p=mark.get(axis).getAsInt();
        return d.has("size")?p:d.get(axis).getAsInt()+(p-24)*d.get("step").getAsInt();
    }
    static boolean annotated(JsonObject mark){return mark.has("ai") && mark.get("ai").getAsBoolean();}
    record View(int left,int top,int edge,int u,int v,int span,int size,int cx,int cz,int step){
        boolean inside(double x,double y){return x>=left && y>=top && x<left+edge && y<top+edge;}
        int blockX(double mouse){return cx+(u-size/2)*step+(int)Math.floor((mouse-left)*span*step/edge);}
        int blockZ(double mouse){return cz+(v-size/2)*step+(int)Math.floor((mouse-top)*span*step/edge);}
        int screenX(int x){return left+(int)Math.floor(((x-cx+.5)/step+size/2-u)*edge/span);}
        int screenZ(int z){return top+(int)Math.floor(((z-cz+.5)/step+size/2-v)*edge/span);}
    }
    static View view(JsonObject data,int x,int y,int edge,int u,int v,int span){
        int step=data.get("step").getAsInt();
        if(step<1 || step>32)throw new IllegalArgumentException("invalid map scale");
        return new View(x,y,edge,u,v,span,samples(data),data.get("x").getAsInt(),data.get("z").getAsInt(),step);
    }
    @Override public void draw(JsonObject data,GuiGraphics g,int width,int mx,int my){
        var font=Minecraft.getInstance().font;
        int height=height();
        g.fill(0,0,width,height,0xff17252e);
        int edge=Math.min(height-8,Math.max(1,width-8));
        var map=view(data,4,4,edge,0,0,samples(data));
        String hovered=terrain(data,g,map,mx,my);
        int left=edge+12,room=width-left-5;
        if(room<18)return;
        line(g,title(),left,6,room,PAPER);
        line(g,data.get("dimension").getAsString(),left,18,room,0xffa9c2cb);
        legend(data,g,left,32,room,Math.min(4,Math.max(1,(height-64)/12)),false);
        if(hovered.isEmpty() && data.has("loaded_pixels") && !data.has("tile_request") && data.get("native_pixels").getAsInt()+data.get("loaded_pixels").getAsInt()==0)
            hovered=tr("unexplored").getString();
        String coords=map.inside(mx,my)?"X "+map.blockX(mx)+"   Z "+map.blockZ(my):"X "+map.cx+"   Z "+map.cz;
        line(g,hovered.isEmpty()?coords:hovered,left,height-33,room,PAPER);
        g.drawString(font,font.plainSubstrByWidth(tr("expand").getString(),room),left,height-16,0xff8bdad1);
    }
    static void line(GuiGraphics g,String text,int x,int y,int width,int color){
        if(width>0){var font=Minecraft.getInstance().font;g.drawString(font,font.plainSubstrByWidth(text,width),x,y,color);}
    }
    static void legend(JsonObject data,GuiGraphics g,int x,int y,int room,int limit,boolean coordinates){
        int index=0,ai=0;
        for(var entry:data.getAsJsonArray("marks")){
            var p=entry.getAsJsonObject();
            boolean annotation=annotated(p);
            String label=(annotation?(++ai)+"  ":"◆  ")+p.get("name").getAsString();
            line(g,label,x,y,room,annotation?GOLD:0xffaecbfc);
            if(coordinates){
                line(g,"X "+markCoordinate(data,p,"x")+"   Z "+markCoordinate(data,p,"z"),x+4,y+10,room-4,0xffa4bdc4);
            }
            y+=coordinates?24:12;
            if(++index>=limit)break;
        }
    }
    static String terrain(JsonObject data,GuiGraphics g,View map,int mx,int my){
        int x=map.left,y=map.top,edge=map.edge;
        var font=Minecraft.getInstance().font;
        g.fill(x-1,y-1,x+edge+1,y+edge+1,0xff748b8f);
        g.blit(MapCardImages.texture(data),x,y,edge,edge,(float)map.u,(float)map.v,map.span,map.span,map.size,map.size);
        var pose=g.pose().last().pose();
        var from=pose.transformPosition(x,y,0,new org.joml.Vector3f());
        var to=pose.transformPosition(x+edge,y+edge,0,new org.joml.Vector3f());
        g.enableScissor((int)Math.floor(from.x),(int)Math.floor(from.y),(int)Math.ceil(to.x),(int)Math.ceil(to.y));
        String hovered="";
        try {
            int px=map.screenX(data.get("player_x").getAsInt()),pz=map.screenZ(data.get("player_z").getAsInt());
            if(map.inside(px,pz)) {
                g.fill(px-4,pz-1,px+5,pz+2,INK);g.fill(px-1,pz-4,px+2,pz+5,INK);
                g.fill(px-3,pz,px+4,pz+1,TEAL);g.fill(px,pz-3,px+1,pz+4,TEAL);
                if(Math.abs(mx-px)<=4 && Math.abs(my-pz)<=4)hovered=tr("player").getString();
            }
            // Draw native pins first so nearby AI labels stay legible.
            for(boolean annotations:new boolean[]{false,true}){
                int index=0;
                for(var entry:data.getAsJsonArray("marks")){
                    var mark=entry.getAsJsonObject();
                    if(annotated(mark)!=annotations)continue;
                    int xx=map.screenX(markCoordinate(data,mark,"x")),zz=map.screenZ(markCoordinate(data,mark,"z"));
                    index++;
                    if(!map.inside(xx,zz))continue;
                    if(annotations){
                        int bx=Math.clamp(xx-4,x,Math.max(x,x+edge-9)),by=Math.clamp(zz-12,y,Math.max(y,y+edge-10));
                        g.fill(xx-1,zz-2,xx+2,zz+1,GOLD);
                        g.fill(bx,by,bx+9,by+10,0xff4a3215);g.fill(bx,by,bx+9,by+1,GOLD);
                        g.drawCenteredString(font,Integer.toString(index),bx+4,by+1,GOLD);
                        if(mx>=bx && mx<bx+9 && my>=by && my<by+10)hovered=mark.get("name").getAsString();
                    }else {
                        g.fill(xx-3,zz-3,xx+4,zz+4,INK);g.fill(xx-2,zz-2,xx+3,zz+3,0xffb5d0ff);
                    }
                    if(Math.abs(mx-xx)<=3 && Math.abs(my-zz)<=3)hovered=mark.get("name").getAsString();
                }
            }
            g.fill(x+2,y+2,x+13,y+13,0xc9162733);g.drawString(font,"N",x+5,y+4,0xffffffff,false);
        } finally {g.disableScissor();}
        return hovered;
    }
    @Override public void click(JsonObject data,int width,int mx,int my){
        var mc=Minecraft.getInstance();
        mc.setScreen(new TerrainMapScreen(mc.screen,this,data));
    }
}

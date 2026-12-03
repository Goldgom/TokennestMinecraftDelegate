package top.goldgom.aibotassist.client.compat;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;

final class TerrainMapScreen extends Screen {
    private final Screen parent;
    private final TerrainMapCard card;
    private final JsonObject data;
    private int zoom=1,u,v,left,top,edge,side;
    private Button minus,plus;
    private double downX,downY;
    private int downU,downV;
    private boolean pressed,dragged;

    TerrainMapScreen(Screen parent,TerrainMapCard card,JsonObject data){
        super(Component.literal(card.title()));this.parent=parent;this.card=card;this.data=data;
    }
    @Override protected void init(){
        int avail=Math.max(1,height-55);
        side=width-avail>=114?Math.min(172,width-avail-16):0;
        edge=Math.max(1,Math.min(avail,width-side-16));
        left=(width-edge-side)/2;top=26;
        minus=addRenderableWidget(Button.builder(Component.literal("−"),b->zoomAt(zoom/2,left+edge*.5,top+edge*.5))
            .bounds(width-82,3,17,18).build());
        plus=addRenderableWidget(Button.builder(Component.literal("+"),b->zoomAt(zoom*2,left+edge*.5,top+edge*.5))
            .bounds(width-63,3,17,18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"),b->onClose()).bounds(width-44,3,40,18).build());
    }
    private TerrainMapCard.View map(){return TerrainMapCard.view(data,left,top,edge,u,v,TerrainMapCard.samples(data)/zoom);}
    private void zoomAt(int target,double mx,double my){
        int next=Math.clamp(target,1,4);
        if(next==zoom)return;
        var old=map();int size=old.size(),span=size/next;
        u=Math.clamp((int)Math.round(u+(mx-left)*(old.span()-span)/edge),0,size-span);
        v=Math.clamp((int)Math.round(v+(my-top)*(old.span()-span)/edge),0,size-span);
        zoom=next;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        g.fill(0,0,width,height,0xff101c24);
        TerrainMapCard.line(g,title.getString()+"   "+data.get("dimension").getAsString(),left,8,width-left-88,TerrainMapCard.PAPER);
        var map=map();
        String hovered=TerrainMapCard.terrain(data,g,map,mx,my);
        if(side>0){
            int sx=left+edge+10;
            TerrainMapCard.line(g,TerrainMapCard.tr("places").getString(),sx,top+2,side-12,TerrainMapCard.PAPER);
            TerrainMapCard.legend(data,g,sx,top+17,side-12,Math.max(1,(edge-35)/24),true);
            TerrainMapCard.line(g,TerrainMapCard.tr("player_key").getString(),sx,top+edge-10,side-12,TerrainMapCard.TEAL);
        }
        int bx=map.inside(mx,my)?map.blockX(mx):map.blockX(left+edge*.5);
        int bz=map.inside(mx,my)?map.blockZ(my):map.blockZ(top+edge*.5);
        String caption=(hovered.isEmpty()?"":hovered+"   ")+"X "+bx+"   Z "+bz+"    "+TerrainMapCard.tr("scale",map.span()*map.step(),zoom).getString();
        TerrainMapCard.line(g,caption,left,top+edge+3,width-left-4,TerrainMapCard.PAPER);
        TerrainMapCard.line(g,TerrainMapCard.tr("controls").getString(),left,top+edge+15,width-left-4,0xffa1bfc4);
        minus.active=zoom>1;plus.active=zoom<4;
        super.render(g,mx,my,delta);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) { /* The map draws its opaque background. */ }
    @Override public boolean mouseScrolled(double mx,double my,double horizontal,double vertical){
        if(!map().inside(mx,my) || vertical==0)return super.mouseScrolled(mx,my,horizontal,vertical);
        zoomAt(vertical>0?zoom*2:zoom/2,mx,my);return true;
    }
    @Override public boolean mouseClicked(double mx,double my,int button){
        if(button!=0 || !map().inside(mx,my))return super.mouseClicked(mx,my,button);
        pressed=true;dragged=false;downX=mx;downY=my;downU=u;downV=v;return true;
    }
    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(!pressed || button!=0)return super.mouseDragged(mx,my,button,dx,dy);
        if(Math.abs(mx-downX)+Math.abs(my-downY)>3)dragged=true;
        var map=map();
        if(dragged){
            u=Math.clamp((int)Math.round(downU-(mx-downX)*map.span()/edge),0,map.size()-map.span());
            v=Math.clamp((int)Math.round(downV-(my-downY)*map.span()/edge),0,map.size()-map.span());
        }
        return true;
    }
    @Override public boolean mouseReleased(double mx,double my,int button){
        if(!pressed || button!=0)return super.mouseReleased(mx,my,button);
        pressed=false;var map=map();if(dragged || !map.inside(mx,my))return true;
        String owner=data.get("markers_mod").getAsString();
        if((owner.equals(card.provider) || card.provider.equals("xaeroworldmap") && owner.equals("xaerominimap"))
            && AgentClientExtensions.builtinActive(owner))
            minecraft.setScreen(new WaypointEditor(this,owner,data.get("scope").getAsString(),map.blockX(mx),map.blockZ(my)));
        return true;
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}

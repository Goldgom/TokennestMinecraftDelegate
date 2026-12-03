package top.goldgom.aibotassist.client.compat;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.Heightmap;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;

final class WaypointEditor extends Screen {
    private final Screen parent;
    private final String provider, scope;
    private final int x,z;
    private EditBox name,y;
    private Component status=Component.empty();
    WaypointEditor(Screen parent,String provider,String scope,int x,int z){
        super(Component.translatable("aibotassist.ext.new_point"));
        this.parent=parent;this.provider=provider;this.scope=scope;this.x=x;this.z=z;
    }
    @Override protected void init(){
        int left=width/2-102,top=height/2-28;
        String previousName=name==null?"":name.getValue();
        String previousHeight=y!=null?y.getValue():minecraft.level.hasChunk(x>>4,z>>4)?
            Integer.toString(minecraft.level.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)):"";
        name=addRenderableWidget(new EditBox(font,left,top,146,20,Component.translatable("aibotassist.ext.name")));
        name.setHint(Component.translatable("aibotassist.ext.name"));name.setMaxLength(48);name.setValue(previousName);
        y=addRenderableWidget(new EditBox(font,left+150,top,54,20,Component.literal("Y")));
        y.setHint(Component.literal("Y"));y.setMaxLength(6);y.setValue(previousHeight);
        addRenderableWidget(Button.builder(Component.translatable("gui.done"),b->save()).bounds(left,top+26,100,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"),b->onClose()).bounds(left+104,top+26,100,20).build());
        setInitialFocus(name);
    }
    private void save(){
        try{
            if(!AgentClientExtensions.builtinActive(provider))throw new IllegalStateException();
            var args=new JsonObject();args.addProperty("scope",scope);args.addProperty("action","add");args.addProperty("name",name.getValue());
            args.addProperty("x",x);args.addProperty("z",z);args.addProperty("y",Integer.parseInt(y.getValue()));
            if(!"completed".equals(NativeMap.waypoints(provider,args).get("status").getAsString()))throw new IllegalArgumentException();
            var center=new JsonObject();center.addProperty("x",x);center.addProperty("z",z);
            try { AgentClientExtensions.active(provider).operations().get(provider+":show").handler().execute(center); }
            finally { onClose(); }
        }catch(Exception | LinkageError error){status=Component.translatable("aibotassist.ext.save_failed");}
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        super.render(g,mx,my,delta);
        g.drawCenteredString(font,title,width/2,height/2-60,0xffeeeeee);
        g.drawCenteredString(font,"X "+x+"   Z "+z,width/2,height/2-43,0xffbacfd5);
        g.drawCenteredString(font,status,width/2,height/2+28,0xffffba82);
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
}

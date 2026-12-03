package top.goldgom.aibotassist.client;

import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import top.goldgom.aibotassist.UtilityDevice;

final class DeviceControlScreen extends Screen {
    private final UtilityDevice device;
    private JsonObject state;
    private Component message=Component.empty();
    private int age, revision;
    private boolean polling, changing;
    private int left, top, span;
    private AgentUi.CyberButton toggle, facing;
    private final java.util.ArrayList<AgentUi.CyberButton> actions=new java.util.ArrayList<>();

    DeviceControlScreen(JsonObject state) {
        super(GuideRecipes.stack(state.get("device").getAsString()).getHoverName());
        this.state=state;
        device=UtilityDevice.find(state.get("device").getAsString());
    }
    private static Component tr(String key,Object... args) { return Component.translatable("aibotassist.device."+key,args); }
    private boolean paused() { return state.get("paused").getAsBoolean(); }
    private Direction direction() { return Direction.byName(state.get("direction").getAsString()); }
    private AgentUi.CyberButton button(int x,int y,int w,Component text,Runnable click) {
        return addRenderableWidget(new AgentUi.CyberButton(x,y,w,18,text,0xff56cff5,click));
    }

    @Override protected void init() {
        span=Math.min(width-12,312);
        left=(width-span)/2;
        top=(height-170)/2;
        int x=left+8,half=(span-20)/2;
        actions.clear();
        toggle=button(x,top+97,half,Component.empty(),()->request(paused()?"start":"stop"));
        actions.add(toggle);
        facing=null;
        if (state.has("direction")) facing=button(x+half+4,top+97,half,Component.empty(),()->request("direction"));
        if (facing!=null) actions.add(facing);
        if (device==UtilityDevice.GENERATOR) actions.add(button(x,top+119,half,tr("load_fuel"),()->request("load_fuel")));
        if (device==UtilityDevice.GENERATOR || device==UtilityDevice.ITEM_PIPE)
            actions.add(button(x+half+4,top+119,half,tr("unload"),()->request("unload")));
        button(x,top+145,half,tr("guide"),()->minecraft.setScreen(new GuidePanel(
            new GuideSpec("ponder",device.id(),1,"","",List.of()),()->minecraft.setScreen(this))));
        button(x+half+4,top+145,half,Component.translatable("gui.done"),this::onClose);
        labels();
    }
    private void labels() {
        for (var action : actions) action.active=!changing && minecraft.player!=null && minecraft.player.mayBuild() && !minecraft.player.isSpectator();
        toggle.setMessage(tr(paused()?"start":"stop"));
        if (facing!=null) facing.setMessage(tr("output",tr("dir."+direction().getName())));
    }
    private void request(String command) {
        boolean view=command.equals("view");
        if (changing || view && polling) return;
        int sent=++revision;
        if (view) polling=true; else { changing=true; labels(); }
        var args=new JsonObject();
        args.addProperty("token",state.get("token").getAsString());
        args.addProperty("command",command);
        if (command.equals("direction")) {
            var faces=Direction.values();
            args.addProperty("direction",faces[(direction().ordinal()+1)%faces.length].getName());
        }
        ClientServerApi.station("device",args).whenComplete((reply,error)->minecraft.execute(()->{
            if (view) polling=false; else changing=false;
            if (sent!=revision || minecraft.screen!=this) return;
            if (error!=null) {
                labels();
                String reason=error.getCause()==null ? error.getMessage() : error.getCause().getMessage();
                message=reason==null ? tr("disconnected") : Component.translatable(reason);
                if ("aibotassist.device.disconnected".equals(reason)) {
                    if (minecraft.player!=null) minecraft.player.displayClientMessage(message,true);
                    onClose();
                }
                return;
            }
            if (!view) message=Component.empty();
            state=reply;
            labels();
        }));
    }
    @Override public void tick() {
        if (++age%12==0) request("view");
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float dt) {
        super.renderBackground(g,mx,my,dt);
        g.fill(left,top,left+span,top+170,0xf31a2632);
        g.fill(left,top,left+span,top+2,0xff56cff5);
        var stack=GuideRecipes.stack(device.id());
        g.renderItem(stack,left+8,top+7);
        g.drawString(font,title,left+29,top+10,0xffe7f4fc);
        var pos=BlockPos.of(state.get("pos").getAsLong());
        g.drawString(font,pos.toShortString(),left+9,top+29,0xffa0acbc);
        var status=tr(paused()?"paused":"enabled");
        g.drawString(font,status,left+span-9-font.width(status),top+29,paused()?0xffe6b576:0xff80d9a0);
        int y=top+47;
        if (state.has("fe")) {
            g.drawString(font,tr("energy",state.get("fe").getAsInt(),state.get("capacity").getAsInt()),left+9,y,0xfff5d78d);
            y+=14;
        }
        if (state.has("cold")) g.drawString(font,tr("fluids",state.get("cold").getAsInt(),state.get("hot").getAsInt(),state.get("capacity").getAsInt()),left+9,y,0xffa7d9ff);
        if (state.has("count")) {
            var name=state.get("count").getAsInt()==0 ? tr("empty") : GuideRecipes.stack(state.get("item").getAsString()).getHoverName();
            var text=tr(device==UtilityDevice.GENERATOR?"fuel":"cargo",name,state.get("count").getAsInt());
            g.drawString(font,font.plainSubstrByWidth(text.getString(),span-18),left+9,y,0xffe2edf7);
            y+=13;
        }
        if (state.has("burn")) g.drawString(font,tr("burn",state.get("burn").getAsInt()),left+9,y,0xffe2edf7);
        g.drawString(font,font.plainSubstrByWidth(message.getString(),span-18),left+9,top+85,0xffffc088);
    }
}

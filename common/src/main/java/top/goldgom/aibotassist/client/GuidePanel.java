package top.goldgom.aibotassist.client;

import dev.architectury.platform.Platform;
import top.goldgom.aibotassist.UtilityDevice;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;
import top.goldgom.aibotassist.client.compat.PonderGuide;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;

/** A child view of the chat screen. Opening or closing it preserves the composer and scroll position. */
final class GuidePanel extends Screen {
    private final GuideSpec spec;
    private final Runnable dismiss;
    private final List<GuideSpec.Step> steps;
    private GuideRecipes book;
    private List<GuideRecipes.Page> pages = List.of();
    private CraftTree.Result tree;
    private GuideScene scene;
    private String mode, selected, error="";
    private int left,top,right,bottom,bodyTop,bodyBottom,page,offset,clock;
    private boolean paused,initialized;
    private final List<String> resources=new ArrayList<>();

    GuidePanel(GuideSpec spec,Runnable dismiss) {
        super(Component.translatable("aibotassist.guide.title"));
        this.spec=spec;this.dismiss=dismiss;mode=spec.type();selected=spec.recipe();
        var device = UtilityDevice.find(spec.item());
        if (!spec.steps().isEmpty()) steps=spec.steps();
        else if (spec.item().equals(GuideSpec.TERMINAL)) steps=StationLesson.steps();
        else steps=device==null ? List.of() : DeviceLesson.steps(device);
    }
    private static Component tr(String key,Object... args){return Component.translatable("aibotassist.guide."+key,args);}
    @Override protected void init() {
        left=Math.max(10,(width-528)/2);right=width-left;top=18;bottom=height-18;
        bodyTop=top+44;bodyBottom=bottom-27;
        if (!initialized) {
            initialized=true;
            try {
                if (mode.equals("ponder")) {
                    if (AgentClientExtensions.builtinActive("create") && Platform.isModLoaded("ponder"))
                        scene=PonderGuide.player(spec,steps);
                    if (scene==null && steps.isEmpty()) error="no_scene";
                } else {
                    book=new GuideRecipes();
                    pages=book.pages(spec.item(),spec.recipe());
                    if (!mode.equals("recipe_view")) calculate();
                }
            } catch (RuntimeException | LinkageError ex) { unavailable(ex); }
        }
        controls();
    }
    private void unavailable(Throwable errorCause){
        com.mojang.logging.LogUtils.getLogger().warn("Guide could not display {}",spec.item(),errorCause);
        error="unavailable"; paused=true;
    }
    private void button(int x,int y,int w,Component text,Runnable action){
        int accent = "×".equals(text.getString()) ? 0xFFF26D6D : 0xFF56CFF5;
        addRenderableWidget(new AgentUi.CyberButton(x,y,w,18,text,accent,action));
    }
    private void controls(){
        clearWidgets();
        button(right-21,top+3,18,Component.literal("×"),this::onClose);
        if (!mode.equals("ponder")) {
            int x=left+6;
            for(String tab:List.of("recipe_view","craft_tree","materials")){
                button(x,top+23,68,tr(tab),()->{
                    if(mode.equals("recipe_view") && !pages.isEmpty()) selected=pages.get(page).id();
                    mode=tab;offset=0;
                    if(!mode.equals("recipe_view")) calculate(); else error="";
                    controls();
                });x+=71;
            }
        } else {
            button(left+6,top+23,63,tr(paused?"play":"pause"),()->{paused=!paused;controls();});
            button(left+72,top+23,63,tr("replay"),()->{seek(0);paused=false;controls();});
        }
        button(left+6,bottom-21,40,Component.literal("◀"),()->navigate(-1));
        button(right-46,bottom-21,40,Component.literal("▶"),()->navigate(1));
    }
    private void calculate(){
        try {
            tree=book.calculate(spec,selected);
            resources.clear();resources.addAll(tree.materials().keySet());
            for(var id:tree.missing().keySet()) if(!tree.materials().containsKey(id)) resources.add(id);
            error="";
        } catch(NoSuchElementException ex){tree=null;error="no_cost";}
        catch(RuntimeException | LinkageError ex){tree=null;unavailable(ex);}
    }
    private int visibleRows(){return Math.max(1,(bodyBottom-bodyTop-18)/20);}
    private int rows(){return tree==null?0:mode.equals("materials")?resources.size():tree.lines().size();}
    private int time(){return scene==null?clock:scene.time();}
    private int duration(){return scene==null?steps.size()*80:scene.duration();}
    private void seek(int t){
        t=Math.max(0,Math.min(Math.max(0,duration()-1),t));
        if(scene!=null) scene.seek(t);else clock=t;
    }
    private void navigate(int direction){
        if(mode.equals("ponder"))seek((time()/80+direction)*80);
        else if(mode.equals("recipe_view"))page=Math.clamp(page+direction,0,Math.max(0,pages.size()-1));
        else offset=Math.clamp(offset+direction*visibleRows(),0,Math.max(0,rows()-visibleRows()));
    }
    @Override public void tick(){
        if(!error.isEmpty())return;
        try {
            if(mode.equals("ponder") && !paused && time()+1<duration()){if(scene!=null)scene.advance();else clock++;}
            if(mode.equals("recipe_view") && !pages.isEmpty())pages.get(page).tick();
        } catch(RuntimeException | LinkageError ex){unavailable(ex);}
    }
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        g.fill(left-2,top-2,right+2,bottom+2,0xff496680);
        g.fill(left,top,right,bottom,0xff172531);
        String name=spec.title().isEmpty()?GuideRecipes.stack(spec.item()).getHoverName().getString():spec.title();
        clipped(g,name+(mode.equals("ponder")?"":" ×"+spec.count()),left+7,top+7,right-left-37,0xffe4f0ff);
        g.fill(left+4,bodyTop,right-4,bodyBottom,0xff101c27);
        g.enableScissor(left+4,bodyTop,right-4,bodyBottom);
        String counter="";
        try {
            if(!error.isEmpty())note(g,tr(error));
            else if(mode.equals("ponder")){
                int index=Math.min(steps.size()-1,time()/80);
                int captionH=0;
                if(index>=0){
                    var lines=font.split(Component.literal(steps.get(index).text()),right-left-24);
                    captionH=Math.min(lines.size(),5)*10+7;
                    int y=bodyBottom-captionH+4;
                    for(var line:lines){if(y+9>bodyBottom)break;g.drawString(font,line,left+10,y,0xffe3f3fe,false);y+=10;}
                }
                int viewH=Math.max(1,bodyBottom-bodyTop-captionH);
                g.enableScissor(left+5,bodyTop,right-5,bodyTop+viewH);
                g.pose().pushPose();
                try {
                    g.pose().translate(left+5,bodyTop,0);
                    if(scene!=null)scene.draw(g,right-left-10,viewH,paused?0:delta);
                    else if(index>=0)fallback(g,index,right-left-10,viewH);
                } finally {g.pose().popPose();g.disableScissor();}
                counter=steps.isEmpty()?time()/20+" s / "+duration()/20+" s":(index+1)+" / "+steps.size();
            }else if(mode.equals("recipe_view")){
                if(pages.isEmpty())note(g,tr("no_recipe"));
                else{
                    var current=pages.get(page);
                    clipped(g,current.title()+"   "+current.id(),left+9,bodyTop+5,right-left-20,0xff9acbe0);
                    int w=Math.max(1,current.width()),h=Math.max(1,current.height());
                    float factor=Math.max(.05f,Math.min(1.6f,Math.min((right-left-24f)/w,(bodyBottom-bodyTop-26f)/h)));
                    if (factor > 1.0f) factor = 1.0f;
                    float x=(left+right-w*factor)/2,y=(bodyTop+16+bodyBottom-h*factor)/2;
                    g.pose().pushPose();
                    try{g.pose().translate(x,y,0);g.pose().scale(factor,factor,1);current.draw(g,(int)Math.floor((mx-x)/factor),(int)Math.floor((my-y)/factor),delta);}
                    finally{g.pose().popPose();}
                    counter=(page+1)+" / "+pages.size();
                }
            }else if(tree!=null) {
                clipped(g,tr(mode.equals("materials")?"cost_hint":"tree_hint").getString(),left+8,bodyTop+4,right-left-16,0xff9acbe0);
                for(int i=offset;i<Math.min(rows(),offset+visibleRows());i++){
                    boolean materials=mode.equals("materials");
                    var line=materials?null:tree.lines().get(i);
                    String id=materials?resources.get(i):line.item();
                    int x=left+10+(materials?0:Math.min(10,line.depth())*8), y=bodyTop+17+(i-offset)*20;
                    var stack=GuideRecipes.stack(id);
                    if(!materials && line.depth()>0)g.fill(x-5,y+8,x,y+9,0xff6397b2);
                    g.renderItem(stack,x,y);
                    String counts=materials?tr("need",tree.materials().getOrDefault(id,0L),tree.missing().getOrDefault(id,0L)).getString()
                        :"×"+line.amount()+"  "+(line.batches()>0?tr("batches",line.batches()).getString():tr(line.detail()).getString());
                    int cw=font.width(counts);
                    clipped(g,stack.getHoverName().getString(),x+20,y+4,Math.max(20,right-x-32-cw),0xffe4eff8);
                    g.drawString(font,counts,right-cw-10,y+4,0xffa5d6b7,false);
                    if(mx>=x && mx<right-8 && my>=y && my<y+17 && line!=null && line.batches()>0)
                        clipped(g,line.detail(),left+8,bodyTop+4,right-left-16,0xffeacb83);
                }
                counter=rows()==0?"0":(offset+1)+"–"+Math.min(rows(),offset+visibleRows())+" / "+rows();
            }
        }catch(RuntimeException | LinkageError ex){unavailable(ex);}
        finally{g.disableScissor();}
        g.pose().pushPose();
        g.pose().translate(0f, 0f, 280f);
        g.drawCenteredString(font,counter,(left+right)/2,bottom-16,0xffbed5e5);
        for(var child:children()) if(child instanceof net.minecraft.client.gui.components.Renderable r)r.render(g,mx,my,delta);
        g.pose().popPose();
    }
    private void fallback(GuiGraphics g,int step,int w,int h){
        var cells=new LinkedHashMap<String,GuideSpec.Cell>();
        for(int i=0;i<=step;i++)for(var c:steps.get(i).blocks())cells.put(c.x()+"/"+c.y()+"/"+c.z(),c);
        var ordered=new ArrayList<>(cells.values());
        ordered.sort(Comparator.comparingInt((GuideSpec.Cell c)->c.x()+c.z()).thenComparingInt(GuideSpec.Cell::y));
        for(var c:ordered){int x=w/2+(c.x()-c.z())*12-8,y=h*2/3+(c.x()+c.z()-6)*5-(c.y()-1)*12;
            String item=switch (c.block()) {
                case "minecraft:water" -> "minecraft:water_bucket";
                case "aibotassist:hot_water" -> "aibotassist:hot_water_bucket";
                default -> c.block();
            };
            g.renderItem(GuideRecipes.stack(item),x,y);}
    }
    private void note(GuiGraphics g,Component msg){g.drawWordWrap(font,msg,left+12,bodyTop+12,right-left-24,0xffd4e1ea);}
    private void clipped(GuiGraphics g,String text,int x,int y,int w,int color){
        g.drawString(font,font.plainSubstrByWidth(text,Math.max(0,w)),x,y,color,false);
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){if(vertical!=0)navigate(vertical>0?-1:1);return true;}
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_ESCAPE){onClose();return true;}
        if(key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT){navigate(key==GLFW.GLFW_KEY_LEFT?-1:1);return true;}
        return super.keyPressed(key,scan,modifiers);
    }
    @Override public void onClose(){dismiss.run();}
    @Override public void removed(){if(scene!=null){scene.close();scene=null;}}
}

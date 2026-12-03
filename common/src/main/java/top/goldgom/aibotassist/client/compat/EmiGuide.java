package top.goldgom.aibotassist.client.compat;

import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.stack.*;
import dev.emi.emi.api.widget.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.*;
import top.goldgom.aibotassist.client.*;

public final class EmiGuide {
    /** Mirrors the existing recipe-query result shape so the same skill works in EMI-only packs. */
    public static com.google.gson.JsonObject query(com.google.gson.JsonObject args) {
        var manager=EmiApi.getRecipeManager();
        if(manager==null)return top.goldgom.aibotassist.AdvancedTools.error("EMI is loading");
        var q=ClientIntegrations.parseRecipeQueryArgs(args);
        int offset=q.offset(),limit=q.limit();
        var out=top.goldgom.aibotassist.AdvancedTools.ok();
        out.addProperty("viewer","EMI");
        var rows=new com.google.gson.JsonArray();
        if(q.item().isEmpty()&&q.category().isEmpty()){
            var all=manager.getCategories();
            all.stream().skip(offset).limit(40).forEach(c->{var row=new com.google.gson.JsonObject();
                row.addProperty("category",c.getId().toString());row.addProperty("title",c.getName().getString());rows.add(row);});
            out.add("categories",rows);out.addProperty("total",all.size());
        } else {
            List<EmiRecipe> matches;
            if(!q.item().isEmpty()){
                var stack=GuideRecipes.stack(q.item());
                if(stack.isEmpty()){
                    boolean isCategory=manager.getCategories().stream().anyMatch(c->c.getId().toString().equals(q.item()));
                    if(isCategory)return top.goldgom.aibotassist.AdvancedTools.error("unknown_item: '"+q.item()+"' 是配方类别ID而非物品ID，请改传 category=\""+q.item()+"\"");
                    return top.goldgom.aibotassist.AdvancedTools.error("unknown_item: "+q.item());
                }
                var input="input".equals(q.role());
                matches=input?manager.getRecipesByInput(EmiStack.of(stack)):manager.getRecipesByOutput(EmiStack.of(stack));
            }else matches=manager.getRecipes();
            var items=matches.stream().filter(r->q.category().isEmpty()||r.getCategory().getId().toString().equals(q.category()))
                .skip(offset).limit(limit+1).toList();
            for(var r:items.subList(0,Math.min(limit,items.size()))){
                var row=new com.google.gson.JsonObject();row.addProperty("recipe_id",Objects.toString(r.getId(),""));
                row.addProperty("category",r.getCategory().getId().toString());row.addProperty("title",r.getCategory().getName().getString());
                var slots=new com.google.gson.JsonArray();
                for(var s:r.getInputs())appendSlot(slots,"INPUT",s);
                for(var s:r.getOutputs())appendSlot(slots,"OUTPUT",s);
                for(var s:r.getCatalysts())appendSlot(slots,"CATALYST",s);
                var machines=new com.google.gson.JsonArray();for(var m:manager.getWorkstations(r.getCategory()))appendSlot(machines,"MACHINE",m);
                row.add("machines",machines);row.add("slots",slots);rows.add(row);
            }
            out.add("recipes",rows);out.addProperty("truncated",items.size()>limit);
        }
        out.addProperty("next_offset",(long)offset+rows.size());return out;
    }
    private static void appendSlot(com.google.gson.JsonArray slots,String role,EmiIngredient ingredient) {
        if(ingredient.isEmpty() || slots.size()>=32)return;
        var slot=new com.google.gson.JsonObject();slot.addProperty("role",role);
        var alternatives=new com.google.gson.JsonArray();var stacks=ingredient.getEmiStacks();
        for(var s:stacks.stream().limit(8).toList()){
            var v=new com.google.gson.JsonObject();v.addProperty("id",s.getId().toString());v.addProperty("name",s.getName().getString());
            v.addProperty("amount",ingredient.getAmount());v.addProperty("chance",ingredient.getChance());
            v.addProperty("kind",s.getKey() instanceof Item?"item":s.getKey() instanceof net.minecraft.world.level.material.Fluid?"fluid":"other");
            alternatives.add(v);
        }
        slot.add("alternatives",alternatives);slot.addProperty("truncated",stacks.size()>8);slots.add(slot);
    }
    public static void pages(ItemStack stack, String selected, List<GuideRecipes.Page> pages) {
        var manager = EmiApi.getRecipeManager();
        if (manager == null) return;
        Set<String> seen = new HashSet<>();
        for (var page : pages) seen.add(page.id());
        for (var r : manager.getRecipesByOutput(EmiStack.of(stack))) {
            if (pages.size() >= 64) break;
            String id = Objects.toString(r.getId(),"");
            if ((!selected.isEmpty() && !selected.equals(id)) || (!id.isEmpty() && !seen.add(id))) continue;
            pages.add(new EmiPage(id,r));
        }
    }
    private static final class EmiPage implements GuideRecipes.Page, WidgetHolder {
        final String id;
        final EmiRecipe recipe;
        List<Widget> widgets;
        EmiPage(String id, EmiRecipe recipe){ this.id=id; this.recipe=recipe; }
        public String id(){return id;}
        public String title(){return "EMI · " + recipe.getCategory().getName().getString();}
        public int getWidth(){return recipe.getDisplayWidth();}
        public int getHeight(){return recipe.getDisplayHeight();}
        public int width(){return getWidth();}
        public int height(){return getHeight();}
        public <T extends Widget> T add(T widget){widgets.add(widget);return widget;}
        public void draw(GuiGraphics g,int mx,int my,float delta) {
            if(widgets==null){widgets=new ArrayList<>();recipe.addWidgets(this);}
            for(var widget:widgets) widget.render(g,mx,my,delta);
        }
    }

    public static void addRoutes(String item,List<CraftTree.Route> routes,Map<String,Long> inventory) {
        var manager = EmiApi.getRecipeManager();
        if (manager == null) return;
        for (var recipe : manager.getRecipesByOutput(EmiStack.of(GuideRecipes.stack(item)))) {
            if (routes.size() >= 128) break;
            if (!recipe.supportsRecipeTree() || recipe.getId()==null || recipe.getOutputs().size()!=1 || !recipe.getCatalysts().isEmpty()) continue;
            String id=recipe.getId().toString();
            if (routes.stream().anyMatch(r -> r.id().equals(id))) continue;
            var out=recipe.getOutputs().getFirst();
            if (!plain(out) || !out.getId().toString().equals(item)) continue;
            var needed=new LinkedHashMap<String,Long>();
            var returned=new LinkedHashMap<String,Long>();
            boolean complete=true;
            for (var slot:recipe.getInputs()) {
                if (slot.isEmpty()) continue;
                if (slot.getChance()!=1 || slot.getAmount()<1) {complete=false;break;}
                var chosen=slot.getEmiStacks().stream().filter(EmiGuide::plain).min(Comparator.<EmiStack>comparingLong(s ->
                    -inventory.getOrDefault(s.getId().toString(),0L)).thenComparing(s->s.getId().toString())).orElse(null);
                if (chosen==null) {complete=false;break;}
                needed.merge(chosen.getId().toString(),slot.getAmount(),Math::addExact);
                var rest=chosen.getRemainder();
                if (!rest.isEmpty()) {
                    if (!plain(rest)) {complete=false;break;}
                    returned.merge(rest.getId().toString(),rest.getAmount(),Math::addExact);
                }
            }
            if (complete && !needed.isEmpty()) routes.add(new CraftTree.Route(id,out.getAmount(),needed,returned,recipe.getCategory().getId().toString()));
        }
    }
    private static boolean plain(EmiStack stack) {
        return stack.getKey() instanceof Item && stack.getComponentChanges().isEmpty() && stack.getChance()==1 && stack.getAmount()>0;
    }
    private EmiGuide() {}
}

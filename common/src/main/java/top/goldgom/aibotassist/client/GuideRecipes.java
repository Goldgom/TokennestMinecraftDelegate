package top.goldgom.aibotassist.client;

import java.util.*;
import dev.architectury.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import top.goldgom.aibotassist.client.compat.*;

public final class GuideRecipes {
    public interface Page {
        String id();
        String title();
        int width();
        int height();
        void draw(GuiGraphics g, int mouseX, int mouseY, float delta);
        default void tick() {}
    }
    public final Map<String,Long> inventory = new HashMap<>();
    private final Map<String,List<RecipeHolder<?>>> byOutput = new HashMap<>(), machineByOutput = new HashMap<>();
    private static final Set<String> MACHINE_TYPES = Set.of("create:pressing","create:mixing","create:compacting","create:cutting",
        "create:milling","create:crushing","mekanism:crushing","mekanism:enriching","mekanism:smelting");
    private final Map<String,List<CraftTree.Route>> routes = new HashMap<>();
    private final Minecraft mc = Minecraft.getInstance();
    public GuideRecipes() {
        if (mc.level == null || mc.player == null) return;
        for (int i=0;i<36;i++) {
            var s=mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.getComponentsPatch().isEmpty()) inventory.merge(id(s),(long)s.getCount(),Long::sum);
        }
        for (var holder : mc.level.getRecipeManager().getRecipes()) {
            var r = holder.value();
            String type=BuiltInRegistries.RECIPE_TYPE.getKey(r.getType()).toString();
            if (MACHINE_TYPES.contains(type) && top.goldgom.aibotassist.api.client.AgentClientExtensions.builtinActive(type.split(":",2)[0])) {
                var out=r.getResultItem(mc.level.registryAccess());
                if (!out.isEmpty() && out.getComponentsPatch().isEmpty()) machineByOutput.computeIfAbsent(id(out),k->new ArrayList<>()).add(holder);
                continue;
            }
            if (!(r instanceof ShapedRecipe || r instanceof ShapelessRecipe || r instanceof AbstractCookingRecipe || r instanceof StonecutterRecipe) || r.isSpecial()) continue;
            var out = r.getResultItem(mc.level.registryAccess());
            if (!out.isEmpty() && out.getComponentsPatch().isEmpty()) byOutput.computeIfAbsent(id(out),k->new ArrayList<>()).add(holder);
        }
    }
    public static String id(ItemStack stack) { return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }
    public static ItemStack stack(String id) {
        var key = ResourceLocation.tryParse(id);
        return key == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(key).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    public CraftTree.Result calculate(GuideSpec spec,String selected) {
        if (!selected.isEmpty() && routes(spec.item()).stream().noneMatch(r -> r.id().equals(selected)))
            throw new NoSuchElementException("unsupported_recipe_cost");
        return CraftTree.calculate(spec.item(),spec.count(),inventory,this::routes,selected,id->{
            var item=stack(id);
            if (item.is(net.minecraft.tags.ItemTags.LOGS) || item.is(net.minecraft.tags.ItemTags.COALS)) return true;
            return item.getTags().anyMatch(key -> {
                var tag=key.location();
                return tag.getNamespace().equals("c") && Set.of("cobblestones","stones","ores","raw_materials","gems","dusts").contains(tag.getPath());
            }) || Set.of("minecraft:cobblestone","minecraft:redstone","minecraft:raw_iron","minecraft:raw_gold","minecraft:raw_copper",
                "minecraft:diamond","minecraft:emerald","minecraft:lapis_lazuli","minecraft:quartz","minecraft:sand","minecraft:gravel").contains(id);
        });
    }

    public List<CraftTree.Route> routes(String item) {
        return routes.computeIfAbsent(item, key -> {
            var list = new ArrayList<CraftTree.Route>();
            for (var holder : byOutput.getOrDefault(key,List.of())) {
                var r=holder.value();
                var slots=new ArrayList<ItemStack>();
                var inputs=new LinkedHashMap<String,Long>();
                boolean supported=true;
                for (var ingredient:r.getIngredients()) {
                    if (ingredient.isEmpty()) { slots.add(ItemStack.EMPTY); continue; }
                    ItemStack chosen=Arrays.stream(ingredient.getItems()).filter(s -> !s.isEmpty() && s.getComponentsPatch().isEmpty() && ingredient.test(s))
                        .min(Comparator.<ItemStack>comparingLong(s -> -inventory.getOrDefault(id(s),0L)).thenComparing(GuideRecipes::id)).orElse(ItemStack.EMPTY);
                    if (chosen.isEmpty()) { supported=false; break; }
                    slots.add(chosen.copyWithCount(1));
                    inputs.merge(id(chosen),1L,Long::sum);
                }
                if (!supported || inputs.isEmpty()) continue;
                var returned = new LinkedHashMap<String,Long>();
                var output=r.getResultItem(mc.level.registryAccess());
                if (r instanceof CraftingRecipe craft) {
                    int w=r instanceof ShapedRecipe shaped ? shaped.getWidth() : Math.min(3,slots.size());
                    int h=(slots.size()+w-1)/w;
                    while (slots.size()<w*h) slots.add(ItemStack.EMPTY);
                    var grid=CraftingInput.of(w,h,slots);
                    if (!craft.matches(grid,mc.level)) continue;
                    var result=craft.assemble(grid,mc.level.registryAccess());
                    if (result.isEmpty() || !ItemStack.matches(result,output)) continue;
                    for (var rest:craft.getRemainingItems(grid)) if (!rest.isEmpty() && rest.getComponentsPatch().isEmpty()) returned.merge(id(rest),(long)rest.getCount(),Long::sum);
                }
                list.add(new CraftTree.Route(holder.id().toString(),output.getCount(),inputs,returned,BuiltInRegistries.RECIPE_TYPE.getKey(r.getType()).toString()));
            }
            for (var holder:machineByOutput.getOrDefault(key,List.of())) {
                var route=machineRoute(holder,key);
                if(route!=null)list.add(route);
            }
            // Prefer ordinary production over unpacking a storage block or crafting an ingot from nuggets.
            list.sort(Comparator.<CraftTree.Route>comparingInt(r -> {
                if (r.inputs().size()!=1) return 1;
                var in=r.inputs().keySet().iterator().next();
                if (in.endsWith("_block") || in.endsWith("_nugget") || in.equals(key)) return 4;
                if (r.process().equals("minecraft:smelting") && in.startsWith("minecraft:raw_")) return 0;
                return 1;
            }).thenComparing(CraftTree.Route::id));
            if (top.goldgom.aibotassist.api.client.AgentClientExtensions.builtinActive("emi")) EmiGuide.addRoutes(key,list,inventory);
            return List.copyOf(list);
        });
    }

    /** Decode only machine formats with a single certain item output and completely described item inputs. */
    private CraftTree.Route machineRoute(RecipeHolder<?> holder,String target) {
        var recipe=holder.value();
        var ops=mc.level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        var encoded=Recipe.CODEC.encodeStart(ops,recipe).result();
        if(encoded.isEmpty() || !encoded.get().isJsonObject())return null;
        var data=encoded.get().getAsJsonObject();
        var type=data.get("type").getAsString();
        var slots=new com.google.gson.JsonArray();
        com.google.gson.JsonObject out;
        if(type.startsWith("create:")){
            var results=data.getAsJsonArray("results");
            if(results==null || results.size()!=1 || !results.get(0).isJsonObject() || !data.has("ingredients"))return null;
            out=results.get(0).getAsJsonObject();slots=data.getAsJsonArray("ingredients");
        }else{
            if(!data.has("input") || !data.has("output") || !data.get("output").isJsonObject())return null;
            out=data.getAsJsonObject("output");slots.add(data.get("input"));
        }
        if(!out.has("id") || !target.equals(out.get("id").getAsString()) || out.has("amount") || out.has("components")
            || (out.has("chance") && out.get("chance").getAsDouble()!=1))return null;
        var inputs=new LinkedHashMap<String,Long>();
        for(var raw:slots){
            if(!raw.isJsonObject())return null;
            var slot=raw.getAsJsonObject();
            if(!Set.of("item","tag","count").containsAll(slot.keySet()))return null;
            var ingredient=Ingredient.CODEC.parse(ops,slot).result();
            if(ingredient.isEmpty())return null;
            var chosen=Arrays.stream(ingredient.get().getItems()).filter(s->!s.isEmpty() && s.getComponentsPatch().isEmpty())
                .min(Comparator.<ItemStack>comparingLong(s->-inventory.getOrDefault(id(s),0L)).thenComparing(GuideRecipes::id));
            if(chosen.isEmpty())return null;
            long n=slot.has("count")?slot.get("count").getAsBigDecimal().longValueExact():1;
            if(n<1)return null;
            inputs.merge(id(chosen.get()),n,Math::addExact);
        }
        return new CraftTree.Route(holder.id().toString(),out.has("count")?out.get("count").getAsLong():1,inputs,Map.of(),type);
    }

    public List<Page> pages(String item,String recipe) {
        var pages=new ArrayList<Page>();
        var stack=stack(item);
        if (stack.isEmpty()) return pages;
        if (top.goldgom.aibotassist.api.client.AgentClientExtensions.builtinActive("jei")) JeiAccess.pages(stack,recipe,pages);
        if (top.goldgom.aibotassist.api.client.AgentClientExtensions.builtinActive("emi")) EmiGuide.pages(stack,recipe,pages);
        if (!pages.isEmpty()) return pages;
        for (var holder:byOutput.getOrDefault(item,List.of())) {
            if (!recipe.isEmpty() && !recipe.equals(holder.id().toString())) continue;
            var r=holder.value();
            var out=r.getResultItem(mc.level.registryAccess());
            pages.add(new Page() {
                public String id(){return holder.id().toString();}
                public String title(){return r.getToastSymbol().getHoverName().getString();}
                public int width(){return 109;}
                public int height(){return 54;}
                public void draw(GuiGraphics g,int mx,int my,float delta) {
                    int width=r instanceof ShapedRecipe s ? s.getWidth() : 3;
                    int i=0;
                    for(var ingredient:r.getIngredients()) {
                        int x=i%width*18,y=i/width*18;i++;
                        g.fill(x,y,x+17,y+17,0xff334255);
                        var opts=ingredient.getItems();
                        if(opts.length>0) g.renderItem(opts[(int)((mc.level.getGameTime()/20)%opts.length)],x+1,y+1);
                    }
                    g.drawString(mc.font,"→",62,22,0xffededed);
                    g.renderItem(out,86,18);g.renderItemDecorations(mc.font,out,86,18);
                }
            });
            if (pages.size()==64) break;
        }
        return pages;
    }
}

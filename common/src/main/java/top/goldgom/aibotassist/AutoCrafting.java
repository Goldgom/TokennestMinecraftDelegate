package top.goldgom.aibotassist;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import java.util.*;

/** Bounded recipe search on a copy. No world/inventory effects until the whole plan succeeds. */
public final class AutoCrafting {
    record TableStep(CraftingInput input, ItemStack output) {}
    public record Result(List<ItemStack> inventory, boolean requires3x3, int crafts, Grid grid, List<TableStep> tableSteps, Map<Item,Integer> withdrawals) {}
    enum Grid {
        BUILTIN(3), STATION_UNAVAILABLE(0), NO_UNIT(0), EXECUTION_UNIT(2), CRAFTING_MODULE(3), NEARBY_TABLE(3);
        final int size;
        Grid(int size) { this.size=size; }
        static Grid forPlayer(ServerPlayer player) {
            if (!SurvivalAccess.strict(player)) return BUILTIN;
            StationEntity rack=SurvivalAccess.active(player);
            int grade=rack==null ? 0 : rack.grade();
            if (grade==0) return STATION_UNAVAILABLE;
            var units=rack.linkedExecutors();
            if (units.isEmpty()) return NO_UNIT;
            for (var unit:units) if (unit.hasCraftingModule()) return CRAFTING_MODULE;
            return EXECUTION_UNIT;
        }
    }

    static final class Unavailable extends IllegalArgumentException {
        final String code,item;
        Unavailable(String code,Item item) {
            super(code+" ("+BuiltInRegistries.ITEM.getKey(item)+")");
            this.code=code; this.item=BuiltInRegistries.ITEM.getKey(item).toString();
        }
    }
    private final ServerPlayer player;
    private final Grid gridAccess;
    private ExecutorStock sources;
    private Map<Item,Integer> withdrawals=new LinkedHashMap<>();
    private int external(Item item) {
        if (sources==null) sources=new ExecutorStock(player);
        return sources.available(item)-withdrawals.getOrDefault(item,0);
    }
    private final Map<Item,List<CraftingRecipe>> byOutput=new HashMap<>();
    private final List<TableStep> tableSteps = new ArrayList<>();
    private boolean skippedLargeRecipe;
    private boolean indexed;
    private Item blockedByGrid;
    private List<ItemStack> stock;
    private final Set<Item> path = new HashSet<>();
    private boolean requires3x3;
    private int attempts, crafts;
    private AutoCrafting(ServerPlayer p, Grid grid) {
        player=p; gridAccess=grid; stock=new ArrayList<>();
        for(int i=0;i<36;i++) stock.add(p.getInventory().getItem(i).copy());
    }
    public static Result prepare(ServerPlayer p, Map<String,Integer> goals) {
        Grid hardware = Grid.forPlayer(p);
        var planner = new AutoCrafting(p,hardware);
        try {
            return planner.plan(goals);
        } catch (Unavailable failure) {
            if (hardware != Grid.NO_UNIT && !(hardware == Grid.EXECUTION_UNIT && planner.skippedLargeRecipe)) throw failure;
            if (WorkbenchCrafting.reachableTables(p).isEmpty()) throw failure;
            return new AutoCrafting(p,Grid.NEARBY_TABLE).plan(goals);
        }
    }
    private Result plan(Map<String,Integer> goals) {
        for(var goal:goals.entrySet()) {
            Item item=BuiltInRegistries.ITEM.get(ResourceLocation.parse(goal.getKey()));
            blockedByGrid=null;
            if(!ensure(item,goal.getValue(),0)) {
                if (gridAccess==Grid.STATION_UNAVAILABLE) throw new Unavailable("workstation_unavailable",item);
                if (gridAccess==Grid.NO_UNIT) throw new Unavailable("execution_unit_or_reachable_table_required",item);
                if (blockedByGrid!=null) throw new Unavailable("crafting_module_or_reachable_table_required",blockedByGrid);
                if (attempts>2048 || crafts>512) throw new Unavailable("recipe_search_limit",item);
                throw new Unavailable(byOutput.containsKey(item) ? "insufficient_crafting_materials" : "no_supported_crafting_recipe",item);
            }
            // Reserve each goal so later recipes cannot consume already promised materials.
            take(item,goal.getValue());
        }
        for(var goal:goals.entrySet()) add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(goal.getKey())),goal.getValue()));
        return new Result(List.copyOf(stock),requires3x3,crafts,gridAccess,List.copyOf(tableSteps),Map.copyOf(withdrawals));
    }
    private boolean plain(ItemStack s) { return !s.isEmpty() && s.getComponentsPatch().isEmpty(); }
    private int count(Item item) { return stock.stream().filter(s->plain(s)&&s.is(item)).mapToInt(ItemStack::getCount).sum(); }
    private void take(Item item,int amount) {
        for(var s:stock) if(plain(s)&&s.is(item)) { int n=Math.min(amount,s.getCount());s.shrink(n);amount-=n;if(amount==0)return; }
        if(amount!=0)throw new IllegalStateException("合成预留库存不足");
    }
    private void add(ItemStack s) { if(!s.isEmpty())stock.add(s.copy()); }
    private List<ItemStack> copy() { return stock.stream().map(ItemStack::copy).collect(java.util.stream.Collectors.toCollection(ArrayList::new)); }
    private List<CraftingRecipe> recipes(Item wanted) {
        if (!indexed) {
            for (var holder:player.server.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
                var recipe=holder.value();
                if (recipe.isSpecial() || !(recipe instanceof ShapedRecipe || recipe instanceof ShapelessRecipe)) continue;
                var output=recipe.getResultItem(player.registryAccess());
                if (!output.isEmpty() && output.getComponentsPatch().isEmpty())
                    byOutput.computeIfAbsent(output.getItem(),ignored->new ArrayList<>()).add(recipe);
            }
            indexed=true;
        }
        return byOutput.getOrDefault(wanted,List.of());
    }

    private int availableIngredients(CraftingRecipe recipe) {
        int available=0;
        for (var ingredient:recipe.getIngredients()) {
            if (!ingredient.isEmpty() && stock.stream().anyMatch(s->plain(s) && ingredient.test(s))) available++;
        }
        return available;
    }

    private boolean ensure(Item wanted,int count,int depth) {
        int lack=count-count(wanted);
        if (lack<=0) return true;
        int pull=Math.min(lack,external(wanted));
        if (pull>0) {
            withdrawals.merge(wanted,pull,Integer::sum);
            add(new ItemStack(wanted,pull));
            if (pull==lack) return true;
        }
        if(depth>10 || attempts>2048 || crafts>512 || !path.add(wanted))return false;
        try {
            if (gridAccess.size==0) return false;
            var candidates=new ArrayList<>(recipes(wanted));
            if (candidates.size()>1) candidates.sort(Comparator.comparingInt(this::availableIngredients).reversed());
            if (gridAccess == Grid.EXECUTION_UNIT && candidates.stream().anyMatch(r -> !r.canCraftInDimensions(2,2)))
                skippedLargeRecipe = true;
            if (!candidates.isEmpty() && candidates.stream().noneMatch(r->r.canCraftInDimensions(gridAccess.size,gridAccess.size))) {
                // A nested recipe is only one possible source of an ingredient. Report a module
                // requirement when every recipe for the requested item itself exceeds the grid.
                if (depth==0) blockedByGrid=wanted;
                return false;
            }
            for(var recipe:candidates) {
                if (!recipe.canCraftInDimensions(gridAccess.size,gridAccess.size)) continue;
                var backup=copy(); var oldWithdrawals=new LinkedHashMap<>(withdrawals); boolean oldGrid=requires3x3;int oldCrafts=crafts, oldSteps=tableSteps.size();
                boolean success=true;
                while(count(wanted)<count) {
                    if(++attempts>2048 || ++crafts>512) {success=false;break;}
                    var ingredients=recipe.getIngredients();
                    if (ingredients.isEmpty() || ingredients.size()>9) {success=false;break;}
                    int width=recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : Math.min(gridAccess.size,ingredients.size());
                    int height=recipe instanceof ShapedRecipe shaped ? shaped.getHeight() : (ingredients.size()+width-1)/width;
                    List<ItemStack> grid=new ArrayList<>(Collections.nCopies(width*height,ItemStack.EMPTY));
                    for(int i=0;i<ingredients.size();i++) {
                        var ingredient=ingredients.get(i); if(ingredient.isEmpty())continue;
                        ItemStack chosen=ItemStack.EMPTY;
                        var choices=new ArrayList<>(Arrays.asList(ingredient.getItems()));
                        choices.sort(Comparator.comparingInt(c->count(c.getItem())>0?0:external(c.getItem())>0?1:2));
                        for(var option:choices) {
                            var branch=copy();var branchWithdrawals=new LinkedHashMap<>(withdrawals);boolean branchGrid=requires3x3;int branchCrafts=crafts, branchSteps=tableSteps.size();
                            if(ensure(option.getItem(),1,depth+1)) { chosen=new ItemStack(option.getItem());take(option.getItem(),1);break; }
                            stock=branch;withdrawals=branchWithdrawals;requires3x3=branchGrid;crafts=branchCrafts;
                            if (gridAccess == Grid.NEARBY_TABLE) tableSteps.subList(branchSteps,tableSteps.size()).clear();
                        }
                        if(chosen.isEmpty()) {success=false;break;}
                        grid.set(i,chosen);
                    }
                    if(!success)break;
                    var input=CraftingInput.of(width,height,grid);
                    if(!recipe.matches(input,player.serverLevel())) {success=false;break;}
                    ItemStack assembled=recipe.assemble(input,player.registryAccess());
                    if(assembled.isEmpty() || !assembled.is(wanted)) {success=false;break;}
                    recipe.getRemainingItems(input).forEach(this::add);
                    add(assembled);
                    if (gridAccess == Grid.NEARBY_TABLE) tableSteps.add(new TableStep(input,assembled.copy()));
                    if(!recipe.canCraftInDimensions(2,2))requires3x3=true;
                }
                if(success)return true;
                stock=backup;withdrawals=oldWithdrawals;requires3x3=oldGrid;crafts=oldCrafts;
                if (gridAccess == Grid.NEARBY_TABLE) tableSteps.subList(oldSteps,tableSteps.size()).clear();
            }
            return false;
        } finally {path.remove(wanted);}
    }
    /** Preserve every simulated remainder; surplus goes to inventory or is dropped, never deleted. */
    public static void commit(ServerPlayer p,Result result) {
        commit(p,result,Map.of());
    }

    static void commit(ServerPlayer p, Result result, Map<String,Integer> buildingCosts) {
        if (result.grid() == Grid.NEARBY_TABLE && !result.tableSteps().isEmpty()) {
            // The real table returns its products to the player before the build can consume them.
            if (!buildingCosts.isEmpty()) ResourceTools.pack(result.inventory(),p.getInventory().getMaxStackSize());
            BlockPos tablePos = WorkbenchCrafting.execute(p,result);
            DroneEffects.dispatchSingle(p, tablePos);
            for (var cost : buildingCosts.entrySet()) {
                var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse(cost.getKey()));
                int remaining=cost.getValue();
                for (int i=0;i<36 && remaining>0;i++) {
                    var stack=p.getInventory().getItem(i);
                    if (stack.is(item) && stack.getComponentsPatch().isEmpty())
                        remaining-=p.getInventory().removeItem(i,remaining).getCount();
                }
                if (remaining!=0) throw new Unavailable("inventory_changed",item);
            }
            return;
        }
        // Reserve construction materials from the plan before packing leftovers into the player inventory.
        // In particular, a full backpack must not eject the blocks just withdrawn from a remote exchange.
        var unspent=new ArrayList<ItemStack>();
        var costs=new HashMap<>(buildingCosts);
        for (var stack:result.inventory()) {
            var rest=stack.copy();
            if (!rest.isEmpty() && !costs.isEmpty() && rest.getComponentsPatch().isEmpty()) {
                String id=BuiltInRegistries.ITEM.getKey(rest.getItem()).toString();
                int need=costs.getOrDefault(id,0);
                int used=Math.min(need,rest.getCount());
                rest.shrink(used);
                if (used==need) costs.remove(id); else costs.put(id,need-used);
            }
            if (!rest.isEmpty()) unspent.add(rest);
        }
        if (!costs.isEmpty()) throw new IllegalStateException("建造合成计划未备齐材料");
        claimInputs(p,result);
        for(int i=0;i<36;i++)p.getInventory().setItem(i,ItemStack.EMPTY);
        for(var rest:unspent) {
            while(!rest.isEmpty()) {
                ItemStack portion=rest.split(Math.min(rest.getCount(),rest.getMaxStackSize()));
                if(!p.getInventory().add(portion))p.drop(portion,false);
            }
        }
        p.getInventory().setChanged();
    }

    static void claimInputs(ServerPlayer player,Result result) {
        StationEntity fabricationUnit=null;
        if (result.crafts()>0 && (result.grid()==Grid.EXECUTION_UNIT || result.grid()==Grid.CRAFTING_MODULE)) {
            var rack=SurvivalAccess.active(player);
            if (rack!=null)
                for (var unit:rack.linkedExecutors()) {
                    if (result.requires3x3() && !unit.hasCraftingModule()) continue;
                    fabricationUnit=unit;
                    break;
                }
            if (fabricationUnit==null) throw new IllegalArgumentException("execution_unit_unavailable");
        }
        ExecutorStock.claim(player,result.withdrawals());
        if (fabricationUnit!=null) fabricationUnit.executorSupply(true);
    }
}

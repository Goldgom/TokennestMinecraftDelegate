package top.goldgom.aibotassist.client.compat;

import com.google.gson.*;
import java.util.*;
import mezz.jei.api.*;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.*;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import top.goldgom.aibotassist.AdvancedTools;
import top.goldgom.aibotassist.StationBlocks;
import top.goldgom.aibotassist.StationEntity;
import top.goldgom.aibotassist.WorkstationRules;
import top.goldgom.aibotassist.client.MultiblockPreviewRenderer;

/** Loaded by JEI only. No reference from common bootstrap, no mandatory runtime dependency. */
@JeiPlugin
public final class JeiAccess implements IModPlugin {
    public record MultiblockSpec(ResourceLocation id, int grade, String dims, List<ItemStack> bom) {}

    public static final RecipeType<MultiblockSpec> MULTIBLOCK_TYPE =
        RecipeType.create("aibotassist", "workstation_multiblock", MultiblockSpec.class);

    private static IJeiRuntime runtime;
    @Override public ResourceLocation getPluginUid() { return ResourceLocation.fromNamespaceAndPath("aibotassist", "recipes"); }

    @Override public void registerCategories(IRecipeCategoryRegistration registration) {
        registration.addRecipeCategories(new MultiblockCategory(registration.getJeiHelpers().getGuiHelper()));
    }

    @Override public void registerRecipes(IRecipeRegistration registration) {
        registration.addRecipes(MULTIBLOCK_TYPE, List.of(
            buildSpec(1, "5×4×4"),
            buildSpec(2, "7×5×5"),
            buildSpec(3, "7×6×6"),
            buildExecutorSpec()
        ));
    }

    @Override public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        for (var block : List.of(
            StationBlocks.TERMINAL, StationBlocks.EXECUTION_UNIT,
            StationBlocks.ANDROID_BAY, StationBlocks.SERVO_ACTUATOR,
            StationBlocks.ACTUATOR_CASING, StationBlocks.ACTUATOR_GLASS,
            StationBlocks.COMPUTE, StationBlocks.ROBOT,
            StationBlocks.DRONE_CONTROLLER, StationBlocks.DRONE_BAY, StationBlocks.VISION_SENSOR,
            StationBlocks.MEMORY_VAULT, StationBlocks.NEURAL_BUS, StationBlocks.CRYO_CONDENSER,
            StationBlocks.MANAGEMENT, StationBlocks.POWER, StationBlocks.COOLANT,
            StationBlocks.WIRELESS, StationBlocks.CORE, StationBlocks.CASING,
            StationBlocks.COLUMN, StationBlocks.GLASS, StationBlocks.INTERFACE, StationBlocks.DATA_PIPE)) {
            registration.addRecipeCatalyst(new ItemStack(block.get()), MULTIBLOCK_TYPE);
        }
    }

    private static MultiblockSpec buildExecutorSpec() {
        Map<Block, Integer> counts = new LinkedHashMap<>();
        for (var part : StationEntity.executorBlueprint(Direction.NORTH)) {
            counts.merge(part.block(), 1, Integer::sum);
        }
        counts.put(StationBlocks.WIRELESS.get(), 1);
        counts.put(StationBlocks.INTERFACE.get(), 1);
        counts.put(StationBlocks.DATA_PIPE.get(), 1);
        List<ItemStack> bom = new ArrayList<>();
        counts.forEach((b, count) -> bom.add(new ItemStack(b, count)));
        return new MultiblockSpec(
            ResourceLocation.fromNamespaceAndPath("aibotassist", "multiblock/execution_unit"),
            0, "5×4×4", List.copyOf(bom));
    }

    private static MultiblockSpec buildSpec(int grade, String dims) {
        Map<Block, Integer> counts = new LinkedHashMap<>();
        for (var part : StationEntity.blueprintForGrade(Direction.NORTH, grade)) {
            counts.merge(part.block(), 1, Integer::sum);
        }
        counts.put(StationBlocks.WIRELESS.get(), 1);
        if (grade >= 2) {
            counts.put(StationBlocks.INTERFACE.get(), 1);
            counts.put(StationBlocks.DATA_PIPE.get(), 2);
        }
        List<ItemStack> bom = new ArrayList<>();
        counts.forEach((b, count) -> bom.add(new ItemStack(b, count)));
        return new MultiblockSpec(
            ResourceLocation.fromNamespaceAndPath("aibotassist", "multiblock/grade_" + grade),
            grade, dims, List.copyOf(bom));
    }

    private static final class MultiblockCategory implements IRecipeCategory<MultiblockSpec> {
        private static final String[] LAYER_PILLS = {"全", "1", "2", "3", "4", "★"};
        private final IDrawable icon;
        private final IDrawable slotBg;
        MultiblockCategory(IGuiHelper gui) {
            this.icon = gui.createDrawableItemStack(new ItemStack(StationBlocks.TERMINAL.get()));
            this.slotBg = gui.getSlotDrawable();
        }
        @Override public RecipeType<MultiblockSpec> getRecipeType() { return MULTIBLOCK_TYPE; }
        @Override public Component getTitle() { return Component.translatable("aibotassist.jei.multiblock"); }
        @Override public int getWidth() { return 186; }
        @Override public int getHeight() { return 132; }
        @Override public IDrawable getIcon() { return icon; }
        @Override public ResourceLocation getRegistryName(MultiblockSpec recipe) { return recipe.id(); }

        @Override public void setRecipe(IRecipeLayoutBuilder builder, MultiblockSpec recipe, IFocusGroup focuses) {
            ItemStack controllerIcon = new ItemStack(recipe.grade() == 0
                ? StationBlocks.EXECUTION_UNIT.get()
                : StationBlocks.TERMINAL.get());
            builder.addSlot(RecipeIngredientRole.OUTPUT, 162, 22)
                .setBackground(slotBg, -1, -1)
                .addItemStack(controllerIcon);
            int idx = 0;
            for (ItemStack stack : recipe.bom()) {
                if (idx >= 20) break;
                int col = idx % 10, row = idx / 10;
                builder.addSlot(RecipeIngredientRole.INPUT, 5 + col * 18, 95 + row * 18)
                    .setBackground(slotBg, -1, -1)
                    .addItemStack(stack);
                idx++;
            }
        }

        @Override public void draw(MultiblockSpec recipe, IRecipeSlotsView slotsView, GuiGraphics g, double mouseX, double mouseY) {
            var font = Minecraft.getInstance().font;

            // Outer dark-slate frame
            g.fill(2, 2, 184, 91, 0xFF101924);
            g.fill(2, 2, 184, 17, 0xFF1A2A3D);
            g.fill(2, 17, 184, 18, 0xFF335070);
            g.fill(2, 90, 184, 91, 0xFF283E56);

            // Bottom BOM recessed tray
            g.fill(2, 92, 184, 131, 0xFF15202D);
            g.fill(2, 92, 184, 93, 0xFF2B425B);

            // Determine active layer slice from hoverable pills [全][1][2][3] at bottom-left of viewport
            int hoveredPill = -1;
            for (int i = 0; i < LAYER_PILLS.length; i++) {
                int px = 6 + i * 14, py = 77;
                if (mouseX >= px && mouseX < px + 13 && mouseY >= py && mouseY < py + 11) {
                    hoveredPill = i;
                    break;
                }
            }
            boolean showFormedSkin = (hoveredPill == 5);
            int maxLayer = switch (hoveredPill) {
                case 1 -> 0;
                case 2 -> 1;
                case 3 -> 2;
                case 4 -> 3;
                default -> 6;
            };

            // Header bar: Grade title on left, active slice badge on right (zero slot collision!)
            String headerTitle;
            if (recipe.grade() == 0) {
                headerTitle = Component.translatable("aibotassist.jei.multiblock.executor", recipe.dims()).getString();
            } else {
                String roman = switch (recipe.grade()) { case 1 -> "Ⅰ"; case 2 -> "Ⅱ"; default -> "Ⅲ"; };
                headerTitle = Component.translatable("aibotassist.jei.multiblock.tier", roman, recipe.dims()).getString();
            }
            g.drawString(font, headerTitle, 7, 5, 0xFFF5D47A, false);
            String sliceText = showFormedSkin
                ? Component.translatable("aibotassist.jei.multiblock.slice_formed").getString()
                : maxLayer >= 6
                    ? Component.translatable("aibotassist.jei.multiblock.slice_full").getString()
                    : Component.translatable("aibotassist.jei.multiblock.slice_layers", maxLayer + 1).getString();
            int sliceW = font.width(sliceText);
            g.drawString(font, sliceText, 179 - sliceW, 5, 0xFF66E8F5, false);

            // Left 3D Viewport (5..91, 20..88) with subtle blueprint framing
            g.fill(5, 20, 91, 88, 0xFF0B121B);
            g.fill(5, 20, 91, 21, 0xFF22364C);
            g.fill(5, 87, 91, 88, 0xFF22364C);
            g.fill(93, 20, 94, 88, 0xFF24384E);

            // Gentle turntable oscillation around front-west angle (-142 deg / 218 deg) so both console & side ports show
            double sec = (System.currentTimeMillis() % 12000L) / 12000.0 * Math.PI * 2.0;
            float yaw = 216f + (float) Math.sin(sec) * 14f;
            float scale = recipe.grade() == 0 ? 8.2f : switch (recipe.grade()) {
                case 3 -> 5.5f;
                case 2 -> 6.6f;
                default -> 8.2f;
            };
            if (showFormedSkin) {
                MultiblockPreviewRenderer.renderFormedPreview(g, recipe.grade() == 0, Math.max(1, recipe.grade()), 48f, 52f, scale, yaw);
            } else if (recipe.grade() == 0) {
                MultiblockPreviewRenderer.renderExecutor(g, maxLayer, 48f, 52f, scale, yaw);
            } else {
                MultiblockPreviewRenderer.renderStation(g, recipe.grade(), maxLayer, 48f, 52f, scale, yaw);
            }

            g.pose().pushPose();
            g.pose().translate(0f, 0f, 260f);
            // Layer selector pills [全][1][2][3][4][★]
            for (int i = 0; i < LAYER_PILLS.length; i++) {
                int px = 6 + i * 14, py = 76;
                boolean active = (hoveredPill == -1 && i == 0) || hoveredPill == i;
                g.fill(px, py, px + 13, py + 10, active ? 0xDD276B85 : 0xAA162433);
                g.fill(px, py, px + 13, py + 1, active ? 0xFF6CF0FA : 0xFF2F4760);
                String pillLabel = i == 0
                    ? Component.translatable("aibotassist.jei.multiblock.pill_all").getString()
                    : LAYER_PILLS[i];
                int tw = font.width(pillLabel);
                g.drawString(font, pillLabel, px + (13 - tw) / 2, py + 1, active ? 0xFFFFFFFF : 0xFF9AB4CE, false);
            }

            // Right telemetry & specs card (x = 97..181, y = 20..88)
            g.drawString(font, Component.translatable("aibotassist.jei.multiblock.controller"), 97, 26, 0xFFC5D8EC, false);
            g.fill(97, 40, 180, 41, 0xFF22354A);
            if (recipe.grade() == 0) {
                g.drawString(font, Component.translatable("aibotassist.jei.multiblock.exec_role"), 97, 44, 0xFFF5C86E, false);
                g.drawString(font, Component.translatable("aibotassist.jei.multiblock.exec_power"), 97, 55, 0xFFAEC8E8, false);
                g.drawString(font, Component.translatable("aibotassist.jei.multiblock.exec_link"), 97, 66, 0xFF7BE3B3, false);
            } else {
                g.drawString(font, Component.translatable("aibotassist.jei.multiblock.cap", WorkstationRules.capacity(recipe.grade())), 97, 44, 0xFF7BE3B3, false);
                g.drawString(font, Component.translatable("aibotassist.jei.multiblock.power", WorkstationRules.energy(recipe.grade())), 97, 55, 0xFFAEC8E8, false);
                g.drawString(font, Component.translatable("aibotassist.jei.multiblock.water", WorkstationRules.waterMb(recipe.grade())), 97, 66, 0xFF75C6FF, false);
            }
            g.drawString(font, Component.translatable("aibotassist.jei.multiblock.hint"), 97, 78, 0xFF8AA2BD, false);
            g.pose().popPose();
        }
    }

    @Override public void onRuntimeAvailable(IJeiRuntime value) {
        runtime = value;
        if (StationBlocks.hideWaterEquipment()) {
            var hidden = List.of(StationBlocks.EXTRACTOR, StationBlocks.PUMP, StationBlocks.PIPE)
                .stream().map(b -> new ItemStack(b.get())).toList();
            var existing = value.getIngredientManager().getAllItemStacks();
            if (existing.stream().anyMatch(s -> hidden.stream().anyMatch(h -> ItemStack.isSameItem(s, h)))) {
                value.getIngredientManager().removeIngredientsAtRuntime(VanillaTypes.ITEM_STACK, hidden);
            }
        }
    }
    @Override public void onRuntimeUnavailable() { runtime = null; }

    public static JsonObject query(JsonObject args){
        if(runtime==null)return AdvancedTools.error("JEI尚未就绪；等待进入世界后重试或使用服务器query_recipes");
        var q=top.goldgom.aibotassist.client.ClientIntegrations.parseRecipeQueryArgs(args);
        int offset=q.offset(),limit=q.limit();
        var manager=runtime.getRecipeManager();var factory=runtime.getJeiHelpers().getFocusFactory();List<IFocus<?>> focuses=new ArrayList<>();
        if(!q.item().isEmpty()){
            var id=ResourceLocation.parse(q.item());
            if(!BuiltInRegistries.ITEM.containsKey(id)){
                boolean isCategory=manager.createRecipeCategoryLookup().get().anyMatch(c->c.getRecipeType().getUid().equals(id));
                if(isCategory)return AdvancedTools.error("unknown_item: '"+id+"' 是JEI配方类别ID而非物品ID，请改传 category=\""+id+"\"");
                return AdvancedTools.error("unknown_item: "+id);
            }
            RecipeIngredientRole role=q.role().equals("input")?RecipeIngredientRole.INPUT:RecipeIngredientRole.OUTPUT;
            focuses.add(factory.createFocus(role,VanillaTypes.ITEM_STACK,new ItemStack(BuiltInRegistries.ITEM.get(id))));
        }
        var categories=manager.createRecipeCategoryLookup().limitFocus(focuses).get().toList();JsonObject o=AdvancedTools.ok();JsonArray rows=new JsonArray();
        if(q.item().isEmpty()&&q.category().isEmpty()){
            for(var c:categories.stream().skip(offset).limit(40).toList()){JsonObject v=new JsonObject();v.addProperty("category",c.getRecipeType().getUid().toString());v.addProperty("title",c.getTitle().getString());rows.add(v);}o.add("categories",rows);o.addProperty("next_offset",offset+rows.size());o.addProperty("total",categories.size());return o;
        }
        int matched=0,errors=0;boolean more=false;
        outer:for(var c:categories){
            if(!q.category().isEmpty()&&!c.getRecipeType().getUid().toString().equals(q.category()))continue;
            try(var recipes=manager.createRecipeLookup(c.getRecipeType()).limitFocus(focuses).get()){
                var iterator=recipes.iterator();while(iterator.hasNext()){
                    Object recipe=iterator.next();if(matched++<offset)continue;if(rows.size()>=limit){more=true;break outer;}
                    try{rows.add(describe(c,recipe));}catch(RuntimeException error){errors++;}
                }
            }
        }
        o.add("recipes",rows);o.addProperty("next_offset",offset+rows.size()+errors);o.addProperty("truncated",more);o.addProperty("unsupported_recipes",errors);
        o.addProperty("note","JEI显示信息，非自动化能力保证。槽位保留替代材料和数量；能量/耗时等仅画在界面的信息不一定包含。先确认机器I/O与侧面配置再建造，严禁凭空编造工业配方。");return o;
    }
    @SuppressWarnings({"unchecked","rawtypes"}) private static JsonObject describe(IRecipeCategory category,Object recipe){
        var manager=runtime.getRecipeManager();JsonObject row=new JsonObject();row.addProperty("category",category.getRecipeType().getUid().toString());row.addProperty("title",category.getTitle().getString());
        ResourceLocation id=category.getRegistryName(recipe);if(id!=null)row.addProperty("recipe_id",id.toString());
        JsonArray catalysts=new JsonArray();manager.createRecipeCatalystLookup(category.getRecipeType()).get().limit(8).forEach(v->catalysts.add(ingredient(v)));row.add("machines",catalysts);
        var layout=manager.createRecipeLayoutDrawable(category,recipe,runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup());
        if(layout.isEmpty()){row.addProperty("layout_unavailable",true);return row;}
        var drawable=(mezz.jei.api.gui.IRecipeLayoutDrawable<?>)layout.get();var views=drawable.getRecipeSlotsView().getSlotViews();JsonArray slots=new JsonArray();
        for(var slot:views.stream().limit(32).toList()){
            JsonObject s=new JsonObject();s.addProperty("role",slot.getRole().name());slot.getSlotName().ifPresent(n->s.addProperty("name",n));
            var alternatives=slot.getAllIngredients().limit(9).toList();JsonArray values=new JsonArray();alternatives.stream().limit(8).forEach(v->values.add(ingredient(v)));s.add("alternatives",values);s.addProperty("truncated",alternatives.size()>8);slots.add(s);
        }
        row.add("slots",slots);row.addProperty("slots_truncated",views.size()>32);return row;
    }
    private static <T> JsonObject ingredient(ITypedIngredient<T> typed){
        var helper=runtime.getIngredientManager().getIngredientHelper(typed.getType());T value=typed.getIngredient();JsonObject o=new JsonObject();
        ResourceLocation loc=helper.getResourceLocation(value);
        o.addProperty("id",loc==null?"":loc.toString());
        o.addProperty("name",Objects.toString(helper.getDisplayName(value),""));
        o.addProperty("amount",helper.getAmount(value));
        o.addProperty("kind",typed.getType().getIngredientClass().getSimpleName());
        if(value instanceof ItemStack stack){o.addProperty("amount",stack.getCount());o.addProperty("has_components",!stack.getComponentsPatch().isEmpty());}return o;
    }
    public static void pages(ItemStack item, String selected, List<top.goldgom.aibotassist.client.GuideRecipes.Page> pages) {
        if (runtime == null) return;
        var factory = runtime.getJeiHelpers().getFocusFactory();
        var focus = factory.createFocus(RecipeIngredientRole.OUTPUT, VanillaTypes.ITEM_STACK, item);
        var manager = runtime.getRecipeManager();
        for (var category : manager.createRecipeCategoryLookup().limitFocus(List.of(focus)).get().toList()) {
            addPages(category, focus, selected, pages);
            if (pages.size() >= 64) break;
        }
    }
    private static <T> void addPages(IRecipeCategory<T> category, IFocus<?> focus, String selected,
                                      List<top.goldgom.aibotassist.client.GuideRecipes.Page> pages) {
        var manager = runtime.getRecipeManager();
        try (var stream = manager.createRecipeLookup(category.getRecipeType()).limitFocus(List.of(focus)).get()) {
            var it = stream.iterator();
            while (it.hasNext() && pages.size() < 64) {
                T recipe = it.next();
                var key = category.getRegistryName(recipe);
                String id = key == null ? "" : key.toString();
                if (!selected.isEmpty() && !selected.equals(id)) continue;
                pages.add(new top.goldgom.aibotassist.client.GuideRecipes.Page() {
                    mezz.jei.api.gui.IRecipeLayoutDrawable<T> layout;
                    public String id() { return id; }
                    public String title() { return "JEI · " + category.getTitle().getString(); }
                    public int width() { return category.getWidth(); }
                    public int height() { return category.getHeight(); }
                    public void tick() { if (layout != null) layout.tick(); }
                    public void draw(net.minecraft.client.gui.GuiGraphics g,int mx,int my,float delta) {
                        if (layout == null) {
                            layout = manager.createRecipeLayoutDrawableOrShowError(category,recipe,runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup());
                            layout.setPosition(0,0);
                        }
                        layout.drawRecipe(g,mx,my);
                        if (layout.isMouseOver(mx,my)) layout.drawOverlays(g,mx,my);
                    }
                });
            }
        }
    }
}

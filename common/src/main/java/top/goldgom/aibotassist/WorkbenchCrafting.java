package top.goldgom.aibotassist;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.phys.BlockHitResult;

/** Fallback for strict-mode crafting using the workstation menu opened by a real block interaction. */
final class WorkbenchCrafting {
    private WorkbenchCrafting() {}

    static List<BlockHitResult> reachableTables(ServerPlayer owner) {
        var level = owner.serverLevel();
        var tables = new ArrayList<BlockHitResult>();
        if (!owner.mayBuild() || owner.isSpectator()) return tables;
        int radius = Math.min(8, (int)Math.ceil(owner.blockInteractionRange()) + 1);
        var center = BlockPos.containing(owner.getEyePosition());
        for (var cell : BlockPos.betweenClosed(center.offset(-radius,-radius,-radius), center.offset(radius,radius,radius))) {
            if (level.isOutsideBuildHeight(cell) || !level.hasChunkAt(cell) || !level.getWorldBorder().isWithinBounds(cell)
                    || !(level.getBlockState(cell).getBlock() instanceof CraftingTableBlock) || !level.mayInteract(owner,cell)) continue;
            var hit = visibleTableFace(owner,cell.immutable());
            if (hit != null) tables.add(hit);
        }
        var eyes = owner.getEyePosition();
        tables.sort(Comparator.comparingDouble(h -> eyes.distanceToSqr(h.getBlockPos().getCenter())));
        return tables;
    }

    private static BlockHitResult visibleTableFace(ServerPlayer owner, BlockPos pos) {
        var hit = FakePlayerService.visibleHit(owner,pos,null);
        if (hit != null) return hit;
        for (var face : Direction.values()) {
            hit = FakePlayerService.visibleHit(owner,pos,face);
            if (hit != null) return hit;
        }
        return null;
    }

    static BlockPos execute(ServerPlayer owner, AutoCrafting.Result plan) {
        var target = plan.tableSteps().getLast().output().getItem();
        if (owner.containerMenu != owner.inventoryMenu) throw new AutoCrafting.Unavailable("close_container_before_crafting",target);
        var candidates = reachableTables(owner);
        if (candidates.isEmpty()) throw new AutoCrafting.Unavailable("no_reachable_crafting_table",target);
        var before = ResourceTools.snapshot(owner);
        var fake = FakePlayerService.nearbyActor(owner);
        var products = new ArrayList<ItemStack>();
        try {
            fake.addTag(FakePlayers.WORKBENCH_ACTOR_TAG);
            fake.getRecipeBook().copyOverData(owner.getRecipeBook());
            for (var candidate : candidates) {
                var pos = candidate.getBlockPos();
                var level = owner.serverLevel();
                if (level != fake.serverLevel() || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                        || !(level.getBlockState(pos).getBlock() instanceof CraftingTableBlock)
                        || !level.mayInteract(owner,pos) || !level.mayInteract(fake,pos)) continue;
                var hit = visibleTableFace(owner,pos);
                if (hit == null) continue;
                fake.moveTo(owner.getX(),owner.getY(),owner.getZ(),owner.getYRot(),owner.getXRot());
                fake.lookAt(Anchor.EYES,hit.getLocation());
                var interaction = fake.gameMode.useItemOn(fake,level,ItemStack.EMPTY,InteractionHand.MAIN_HAND,hit);
                // A protection/interaction hook may consume the click without opening a crafting menu.
                if (!(fake.containerMenu instanceof CraftingMenu menu)) continue;
                try {
                    if (!interaction.consumesAction() || !menu.stillValid(fake)) continue;
                    if (!ResourceTools.unchanged(owner,before)) throw new AutoCrafting.Unavailable("inventory_changed",target);
                    // With limited crafting enabled the menu rejects locked recipes. Catch a locked
                    // intermediate before taking any ingredient from the real inventory.
                    if (level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_LIMITED_CRAFTING)) {
                        for (var step : plan.tableSteps()) {
                            var recipe = level.getRecipeManager().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,step.input(),level);
                            if (recipe.isEmpty() || !owner.getRecipeBook().contains(recipe.get()))
                                throw new AutoCrafting.Unavailable("crafting_table_recipe_unavailable",step.output().getItem());
                        }
                    }
                    products.addAll(ExecutorStock.claim(owner,plan.withdrawals()));
                    for (var step : plan.tableSteps()) {
                        if (!menu.stillValid(fake)) throw new AutoCrafting.Unavailable("crafting_table_unavailable",target);
                        var input = step.input();
                        for (int i=0; i<input.size(); i++) {
                            var ingredient = input.getItem(i);
                            if (ingredient.isEmpty()) continue;
                            int slot = 1 + i % input.width() + 3 * (i / input.width());
                            menu.getSlot(slot).set(takeIngredient(owner,products,ingredient));
                        }
                        var result = menu.getSlot(0);
                        if (!ItemStack.matches(result.getItem(),step.output()) || !result.mayPickup(fake))
                            throw new AutoCrafting.Unavailable("crafting_table_recipe_unavailable",step.output().getItem());
                        menu.clicked(0,0,ClickType.PICKUP,fake);
                        if (!ItemStack.matches(menu.getCarried(),step.output()))
                            throw new AutoCrafting.Unavailable("crafting_table_result_changed",step.output().getItem());
                        collect(menu,fake,products);
                    }
                    return pos;
                } finally {
                    collect(menu,fake,products);
                    fake.closeContainer();
                }
            }
            throw new AutoCrafting.Unavailable("crafting_table_interaction_denied",target);
        } finally {
            // Return only actual stacks left by the menu, including container items and any finished intermediates.
            // A failed click must never mint the simulated result or discard borrowed ingredients.
            drainInventory(fake,products);
            if (!products.isEmpty()) {
                var stock = ResourceTools.snapshot(owner);
                stock.addAll(products);
                List<ItemStack> packed = null;
                try { packed = ResourceTools.pack(stock,owner.getInventory().getMaxStackSize()); }
                catch (IllegalArgumentException full) { /* A hook or an implicit build craft may leave surplus. */ }
                if (packed != null) {
                    for (int i=0; i<36; i++) owner.getInventory().setItem(i,i<packed.size() ? packed.get(i) : ItemStack.EMPTY);
                } else {
                    for (var stack : products) if (!stack.isEmpty()) owner.getInventory().placeItemBackInInventory(stack);
                }
            }
            owner.getInventory().setChanged();
            owner.inventoryMenu.broadcastChanges();
            fake.discard();
        }
    }

    private static ItemStack takeIngredient(ServerPlayer owner, List<ItemStack> products, ItemStack ingredient) {
        for (var stack : products)
            if (ItemStack.isSameItemSameComponents(stack,ingredient) && !stack.isEmpty()) return stack.split(1);
        var inventory = owner.getInventory();
        for (int i=0; i<36; i++)
            if (ItemStack.isSameItemSameComponents(inventory.getItem(i),ingredient)) return inventory.removeItem(i,1);
        throw new AutoCrafting.Unavailable("inventory_changed",ingredient.getItem());
    }

    private static void collect(CraftingMenu menu, ServerPlayer fake, List<ItemStack> products) {
        if (!menu.getCarried().isEmpty()) {
            products.add(menu.getCarried());
            menu.setCarried(ItemStack.EMPTY);
        }
        for (int i=1; i<=9; i++) {
            var slot = menu.getSlot(i);
            if (slot.hasItem()) products.add(slot.remove(slot.getItem().getCount()));
        }
        drainInventory(fake,products);
    }

    private static void drainInventory(ServerPlayer fake, List<ItemStack> products) {
        var inventory = fake.getInventory();
        for (int i=0; i<inventory.getContainerSize(); i++) {
            if (!inventory.getItem(i).isEmpty()) products.add(inventory.removeItemNoUpdate(i));
        }
    }
}

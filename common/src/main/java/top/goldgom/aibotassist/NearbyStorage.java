package top.goldgom.aibotassist;

import com.google.gson.*;
import dev.architectury.event.events.common.InteractionEvent;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.*;

final class NearbyStorage {
    static JsonObject handle(ServerPlayer p, JsonObject args) {
        String action = args.get("action").getAsString();
        JsonObject result = new JsonObject();
        JsonArray stacks = new JsonArray();
        result.add("items", stacks);
        var level = p.serverLevel();
        if (!p.isAlive() || p.isSpectator() || p.containerMenu != p.inventoryMenu) throw new IllegalArgumentException("请先关闭容器界面");
        boolean search = action.equals("search");
        BlockPos origin = p.blockPosition();
        if (!search) origin = new BlockPos(args.get("x").getAsBigDecimal().intValueExact(), args.get("y").getAsBigDecimal().intValueExact(), args.get("z").getAsBigDecimal().intValueExact());
        int r = search ? 5 : 0;
        int matched = 0;
        Set<BlockPos> visited = new HashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-r,-r,-r), origin.offset(r,r,r))) {
            if (!level.hasChunkAt(pos) || p.distanceToSqr(pos.getCenter()) > 36 || !level.mayInteract(p, pos)) continue;
            var be = level.getBlockEntity(pos);
            if (!(be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity) || visited.contains(pos)) continue;
            if (InteractionEvent.RIGHT_CLICK_BLOCK.invoker().click(p, InteractionHand.MAIN_HAND, pos, Direction.UP).isFalse()) continue;
            // Use the actual menu provider: honors locks, obstructed lids, both halves of double chests and loot generation.
            var provider = level.getBlockState(pos).getMenuProvider(level,pos);
            if (provider == null || !(provider.createMenu(0, p.getInventory(), p) instanceof ChestMenu menu)) continue;
            try {
                var box = menu.getContainer();
                if (!box.stillValid(p)) continue;
                if (search) {
                    var state = level.getBlockState(pos);
                    if (be instanceof ChestBlockEntity && state.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)
                        && state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE)
                        visited.add(pos.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(state)));
                    for (int i = 0; i < box.getContainerSize() && stacks.size() < 128; i++) {
                        var stack = box.getItem(i);
                        if (stack.isEmpty()) continue;
                        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                        if (args.has("item") && !args.get("item").getAsString().equals(id)) continue;
                        var row = new JsonObject();
                        row.addProperty("x", pos.getX()); row.addProperty("y", pos.getY()); row.addProperty("z", pos.getZ());
                        row.addProperty("item", id); row.addProperty("count", stack.getCount());
                        stacks.add(row);
                    }
                } else if (action.equals("take")) {
                    int wanted = args.get("count").getAsBigDecimal().intValueExact();
                    if (wanted < 1 || wanted > 4096) throw new IllegalArgumentException("数量须为1至4096");
                    String id = args.get("item").getAsString();
                    for (int i = 0; i < box.getContainerSize() && matched < wanted; i++) {
                        var stack = box.getItem(i);
                        if (!id.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) continue;
                        int n = Math.min(stack.getCount(), wanted - matched);
                        var transfer = stack.copyWithCount(n);
                        // Place only in ordinary inventory slots. Creative Inventory.add may void overflow.
                        for (int pass = 0; pass < 2; pass++) for (int j = 0; j < 36 && !transfer.isEmpty(); j++) {
                            var dest = p.getInventory().getItem(j);
                            if (pass == 0 && !dest.isEmpty() && ItemStack.isSameItemSameComponents(dest, transfer)) {
                                int fit = Math.min(transfer.getCount(), dest.getMaxStackSize() - dest.getCount());
                                dest.grow(fit); transfer.shrink(fit);
                            } else if (pass == 1 && dest.isEmpty()) p.getInventory().setItem(j, transfer.split(transfer.getMaxStackSize()));
                        }
                        matched += n - transfer.getCount(); stack.shrink(n - transfer.getCount());
                    }
                    box.setChanged(); p.getInventory().setChanged(); p.inventoryMenu.broadcastChanges();
                    if (matched > 0) DroneEffects.dispatchSingle(p, pos);
                    result.addProperty("moved", matched);
                } else if (action.equals("sort")) {
                    List<ItemStack> contents = new ArrayList<>();
                    for (int i = 0; i < box.getContainerSize(); i++) if (!box.getItem(i).isEmpty()) contents.add(box.getItem(i).copy());
                    contents.sort(Comparator.comparing(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()));
                    for (int i = 0; i < box.getContainerSize(); i++) box.setItem(i, i < contents.size() ? contents.get(i) : ItemStack.EMPTY);
                    box.setChanged();
                    DroneEffects.dispatchSingle(p, pos);
                } else throw new IllegalArgumentException("未知箱子操作");
                if (!search) return result;
            } finally { menu.removed(p); }
        }
        if (!search) throw new IllegalArgumentException("六格内没有可以打开的箱子或木桶");
        return result;
    }
}

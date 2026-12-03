package top.goldgom.aibotassist.neoforge;

import net.minecraft.world.item.*;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import top.goldgom.aibotassist.ExecutorStock;

record SidedExecutorStorage(Object identity, IItemHandler handler) implements ExecutorStock.Source {
    static void register() {
        ExecutorStock.registerSidedInventory((player, pos, face) -> {
            var handler = player.serverLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, face);
            return handler == null ? null : new SidedExecutorStorage(pos, handler);
        });
    }
    private int pull(Item item, int wanted, boolean simulate) {
        int count = 0;
        for (int i = 0; i < handler.getSlots() && count < wanted; i++) {
            var sample = handler.extractItem(i, wanted - count, true);
            if (!sample.is(item) || !sample.getComponentsPatch().isEmpty()) continue;
            count += simulate ? sample.getCount() : handler.extractItem(i, sample.getCount(), false).getCount();
        }
        return count;
    }
    public void collectTypes(java.util.Set<Item> items) {
        for (int i = 0; i < handler.getSlots(); i++) {
            var sample = handler.extractItem(i, 1, true);
            if (!sample.isEmpty() && sample.getComponentsPatch().isEmpty()) items.add(sample.getItem());
        }
    }

    public int available(Item item, int limit) { return pull(item, limit, true); }
    public int extract(Item item, int count) { return pull(item, count, false); }
    public int insert(ItemStack stack) {
        var rest = stack;
        for (int i = 0; i < handler.getSlots() && !rest.isEmpty(); i++) rest = handler.insertItem(i, rest, false);
        return stack.getCount() - rest.getCount();
    }
}

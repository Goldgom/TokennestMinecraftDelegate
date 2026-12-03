package top.goldgom.aibotassist.fabric;

import net.fabricmc.fabric.api.transfer.v1.item.*;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.world.item.*;
import top.goldgom.aibotassist.ExecutorStock;

record SidedExecutorStorage(Object identity, Storage<ItemVariant> storage) implements ExecutorStock.Source {
    static void register() {
        ExecutorStock.registerSidedInventory((player, pos, side) -> {
            var storage = ItemStorage.SIDED.find(player.serverLevel(), pos, side);
            return storage == null ? null : new SidedExecutorStorage(pos, storage);
        });
    }
    public void collectTypes(java.util.Set<Item> items) {
        for (var view : storage.nonEmptyViews()) {
            var sample = view.getResource().toStack();
            if (!sample.isEmpty() && sample.getComponentsPatch().isEmpty()) items.add(sample.getItem());
        }
    }

    public int available(Item item, int limit) {
        try (var tx = Transaction.openOuter()) { return (int) storage.extract(ItemVariant.of(item), limit, tx); }
    }
    public int extract(Item item, int count) {
        try (var tx = Transaction.openOuter()) {
            int taken = (int) storage.extract(ItemVariant.of(item), count, tx);
            tx.commit();
            return taken;
        }
    }
    public int insert(ItemStack stack) {
        try (var tx = Transaction.openOuter()) {
            int stored = (int) storage.insert(ItemVariant.of(stack), stack.getCount(), tx);
            tx.commit();
            return stored;
        }
    }
}

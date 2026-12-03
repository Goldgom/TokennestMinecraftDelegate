package top.goldgom.aibotassist.neoforge;

import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.parts.IPartHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.StorageHelper;
import appeng.helpers.InterfaceLogicHost;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntity;
import top.goldgom.aibotassist.ExecutorStock;

record MeExecutorStock(IGrid identity, IActionSource actor) implements ExecutorStock.Source {
    static void register() {
        ExecutorStock.registerBuiltin(net.minecraft.resources.ResourceLocation.parse("ae2:interface"),
            (player,port,neighbour,face) -> at(player,neighbour,face));
    }
    static ExecutorStock.Source at(ServerPlayer player, BlockEntity neighbour, Direction face) {
        Object device = neighbour instanceof IPartHost cable ? cable.getPart(face) : neighbour;
        if (!(device instanceof InterfaceLogicHost) || !(device instanceof IActionHost host)) return null;
        var node = host.getActionableNode();
        return node == null || !node.isActive() ? ExecutorStock.INACCESSIBLE : new MeExecutorStock(node.getGrid(), IActionSource.ofPlayer(player, host));
    }

    private int transfer(Item item, int amount, Actionable mode) {
        return (int) StorageHelper.poweredExtraction(identity.getEnergyService(), identity.getStorageService().getInventory(),
            AEItemKey.of(item), amount, actor, mode);
    }

    public int insert(net.minecraft.world.item.ItemStack stack) {
        return (int) StorageHelper.poweredInsert(identity.getEnergyService(), identity.getStorageService().getInventory(),
            AEItemKey.of(stack), stack.getCount(), actor);
    }

    public void collectTypes(java.util.Set<Item> items) {
        for (var entry : identity.getStorageService().getInventory().getAvailableStacks()) {
            if (entry.getKey() instanceof AEItemKey key && key.toStack().getComponentsPatch().isEmpty())
                items.add(key.getItem());
        }
    }

    public int available(Item item, int limit) { return transfer(item, limit, Actionable.SIMULATE); }
    public int extract(Item item, int amount) { return transfer(item, amount, Actionable.MODULATE); }
}

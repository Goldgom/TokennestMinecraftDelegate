package top.goldgom.aibotassist.neoforge;

import mekanism.api.Action;
import mekanism.api.security.*;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.tile.qio.TileEntityQIODashboard;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import top.goldgom.aibotassist.ExecutorStock;

record MekExecutorStock(QIOFrequency identity) implements ExecutorStock.Source {
    static void register() {
        ExecutorStock.registerBuiltin(ResourceLocation.parse("mekanism:qio_dashboard"), (player, port, device, side) -> {
            if (!IBlockSecurityUtils.INSTANCE.canAccess(player, player.serverLevel(), device.getBlockPos(), device))
                return ExecutorStock.INACCESSIBLE;
            if (!(device instanceof TileEntityQIODashboard dashboard)) return null;
            var frequency = dashboard.getFrequency();
            if (frequency == null || !(frequency.getSecurity() == SecurityMode.PUBLIC || frequency.ownerMatches(player.getUUID())
                    || mekanism.common.lib.security.SecurityUtils.get().isTrusted(frequency.getSecurity(), frequency.getOwner(), player.getUUID()))) return ExecutorStock.INACCESSIBLE;
            return new MekExecutorStock(frequency);
        });
    }
    public void collectTypes(java.util.Set<Item> items) {
        identity.forAllStored((stack, count) -> {
            if (count > 0 && stack.getComponentsPatch().isEmpty()) items.add(stack.getItem());
        });
    }

    public int available(Item item, int limit) { return (int) identity.massExtract(new ItemStack(item), limit, Action.SIMULATE); }
    public int extract(Item item, int count) { return (int) identity.massExtract(new ItemStack(item), count, Action.EXECUTE); }
    public int insert(ItemStack stack) { return (int) identity.massInsert(stack, stack.getCount(), Action.EXECUTE); }
}

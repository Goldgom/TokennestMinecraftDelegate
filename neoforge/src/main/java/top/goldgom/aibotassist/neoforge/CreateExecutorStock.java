package top.goldgom.aibotassist.neoforge;

import com.simibubi.create.api.packager.unpacking.UnpackingHandler;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.packager.IdentifiedInventory;
import com.simibubi.create.content.logistics.packager.PackagerBlockEntity;
import com.simibubi.create.content.logistics.packager.PackagingRequest;
import com.simibubi.create.content.logistics.packagerLink.LogisticsManager;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour.RequestType;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.content.logistics.stockTicker.StockTickerBlockEntity;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import top.goldgom.aibotassist.*;

record CreateExecutorStock(UUID identity, StationEntity destination, IdentifiedInventory excluded) implements ExecutorStock.Delivery {
    static ExecutorStock.Source at(ServerPlayer player, StationEntity port, BlockEntity neighbour) {
        if (!(neighbour instanceof StockTickerBlockEntity ticker)) return null;
        if (ticker.behaviour == null || ticker.behaviour.freqId == null || !ticker.behaviour.mayInteract(player))
            return ExecutorStock.INACCESSIBLE;
        var level=player.serverLevel();
        boolean receiver=false;
        for (var side:Direction.values()) {
            var pos=port.getBlockPos().relative(side);
            if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof PackagerBlockEntity packager
                    && packager.getBlockState().getOptionalValue(BlockStateProperties.FACING).orElse(null)==side) {
                receiver=true;
                break;
            }
        }
        if (!receiver) return ExecutorStock.INACCESSIBLE;
        // A packager facing the destination can receive parcels, but must never order its own stock.
        var excluded = new IdentifiedInventory(face -> port.getBlockPos().equals(face.getPos()), null);
        return new CreateExecutorStock(ticker.behaviour.freqId, port, excluded);
    }

    public void collectTypes(java.util.Set<Item> items) {
        for (var entry : LogisticsManager.getSummaryOfNetwork(identity, false).getStacks()) {
            if (!entry.stack.isEmpty() && entry.stack.getComponentsPatch().isEmpty()) items.add(entry.stack.getItem());
        }
    }

    public int available(Item item, int limit) {
        return Math.clamp(LogisticsManager.getStockOf(identity, new ItemStack(item), excluded), 0, limit);
    }

    public int order(Item item, int amount) {
        var order = PackageOrderWithCrafts.simple(List.of(new BigItemStack(new ItemStack(item), amount)));
        var requests = LogisticsManager.findPackagersForRequest(identity, order, excluded, destination.deliveryAddress());
        if (requests.isEmpty() || requests.keySet().stream().anyMatch(p -> p.isTooBusyFor(RequestType.PLAYER))) return 0;
        int accepted = requests.values().stream().mapToInt(PackagingRequest::getCount).sum();
        LogisticsManager.performPackageRequests(requests);
        return accepted;
    }

    static void register() {
        ExecutorStock.registerBuiltin(net.minecraft.resources.ResourceLocation.parse("create:stock_ticker"),
            (player,port,neighbour,face) -> at(player,port,neighbour));
        UnpackingHandler.REGISTRY.register(StationBlocks.EXCHANGE.get(), (level, pos, state, side, stacks, order, simulate) ->
            level.getBlockEntity(pos) instanceof StationEntity exchange && exchange.unpackDelivery(stacks, simulate));
    }
}

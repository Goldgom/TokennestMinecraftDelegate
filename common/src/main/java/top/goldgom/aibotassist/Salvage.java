package top.goldgom.aibotassist;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Transfers actual loot without creative inventory's discard-on-overflow behavior. */
final class Salvage {
    static List<StationEntity> exchanges(ServerPlayer player) {
        if (player.isCreative() || SurvivalAccess.settings(player.server).tier==1 || SurvivalAccess.hasCreativeTerminal(player)) return List.of();
        var rack=SurvivalAccess.active(player);
        return rack!=null && rack.grade()>0 ? rack.exchanges() : List.of();
    }
    /** Called after the plan validates the block, its tool and the player's break permission. */
    static boolean mine(ServerPlayer player, BlockState state, BlockPos pos, ItemStack tool) {
        var level=player.serverLevel();
        boolean harvest=(player.isCreative() || SurvivalAccess.hasCreativeTerminal(player) || !state.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(state))
            && level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS);
        var loot=harvest ? Block.getDrops(state,level,pos,level.getBlockEntity(pos),player,tool.copy()) : List.<ItemStack>of();
        var caches=exchanges(player);
        if (!loot.isEmpty()) {
            int cacheSlots = caches.stream().mapToInt(StationEntity::getContainerSize).sum();
            var room=new SimpleContainer(cacheSlots+36);
            int idx = 0;
            for (var c : caches) {
                for (int i = 0; i < c.getContainerSize(); i++) room.setItem(idx++, c.getItem(i).copy());
            }
            for(int i=0;i<36;i++) room.setItem(cacheSlots+i,player.getInventory().getItem(i).copy());
            for(var stack:loot) {
                var test=stack.copy();
                insert(room,room.getContainerSize(),test);
                if (!test.isEmpty()) return false;
            }
        }
        if (!level.destroyBlock(pos,false,player)) return false;
        if (harvest) {
            collect(player,loot,caches);
            state.spawnAfterBreak(level,pos,tool,!player.isCreative());
        }
        return true;
    }
    static void collect(ServerPlayer player, List<ItemStack> loot, boolean direct) {
        collect(player,loot,direct ? List.of() : exchanges(player));
    }
    private static void collect(ServerPlayer player, List<ItemStack> loot, List<StationEntity> caches) {
        for (var stack:loot) {
            for (var cache : caches) {
                if (stack.isEmpty()) break;
                insert(cache,cache.getContainerSize(),stack);
            }
            insert(player.getInventory(),36,stack);
            if (!stack.isEmpty()) player.drop(stack,false);
        }
    }
    static void insert(Container inventory,int slots,ItemStack stack) {
        for (boolean empty:new boolean[]{false,true}) {
            for (int i=0;i<slots && !stack.isEmpty();i++) {
                var current=inventory.getItem(i);
                if (current.isEmpty()!=empty || !empty && !ItemStack.isSameItemSameComponents(stack,current)) continue;
                int room=Math.min(inventory.getMaxStackSize(),stack.getMaxStackSize())-current.getCount();
                int n=Math.min(stack.getCount(),room);
                if(n<=0) continue;
                if (empty) inventory.setItem(i,stack.split(n));
                else { current.grow(n);stack.shrink(n); }
                inventory.setChanged();
            }
        }
    }
    private Salvage() {}
}

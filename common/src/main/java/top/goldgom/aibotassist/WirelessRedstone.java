package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import top.goldgom.aibotassist.api.*;

/** Six independently latched outputs. Pairing follows both the rack position and its data module. */
public final class WirelessRedstone extends BlockEntity {
    private BlockPos rackPos;
    private UUID instance;
    private String name = "";
    private final int[] outputs = new int[6];

    WirelessRedstone(BlockPos pos, BlockState state) { super(StationBlocks.REDSTONE_ENTITY.get(), pos, state); }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (rackPos != null && instance != null) {
            tag.putLong("Rack", rackPos.asLong());
            tag.putUUID("Instance", instance);
        }
        tag.putString("Name", name);
        tag.putIntArray("Outputs", outputs);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        rackPos = tag.contains("Rack") ? BlockPos.of(tag.getLong("Rack")) : null;
        instance = tag.hasUUID("Instance") ? tag.getUUID("Instance") : null;
        name = tag.getString("Name");
        int[] saved = tag.getIntArray("Outputs");
        for (int i = 0; i < outputs.length; i++) outputs[i] = i < saved.length ? Math.clamp(saved[i], 0, 15) : 0;
    }

    private boolean belongsTo(StationEntity rack, UUID id) {
        return id.equals(instance) && rack.getBlockPos().equals(rackPos);
    }

    private void unlink(ServerLevel level) {
        if (rackPos != null && level.hasChunkAt(rackPos) && level.getBlockEntity(rackPos) instanceof StationEntity rack
                && rack.redstoneNodes.remove(worldPosition)) rack.setChanged();
    }

    private void pair(ServerPlayer player, ItemStack remote) {
        var level = player.serverLevel();
        var rack = SurvivalAccess.remote(player, remote);
        if (rack == null || rack.grade() == 0 || !level.mayInteract(player, rack.getBlockPos()) ||
                !rack.canOpen(player) || rack.getBlockPos().distSqr(worldPosition) > 128 * 128)
            throw new IllegalArgumentException("请先用无线终端配对同维度 128 格内的无线服务器");
        var module = rack.dataModule();
        if (module == null) throw new IllegalArgumentException("服务器缺少数据模块");
        if (!belongsTo(rack, module.dataId())) {
            unlink(level);
            rackPos = rack.getBlockPos();
            instance = module.dataId();
            Arrays.fill(outputs, 0);
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
        }
        rack.redstoneNodes.add(worldPosition);
        rack.setChanged();
        setChanged();
        player.displayClientMessage(Component.translatable("aibotassist.redstone.paired", label()), true);
    }

    private String label() { return name.isEmpty() ? worldPosition.toShortString() : name; }
    private void rename(String value) {
        value = value.strip();
        if (value.isEmpty() || value.length() > 48 || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("节点名称需要 1 至 48 个可显示字符");
        name = value;
        setChanged();
    }

    static void register() {
        AgentServerExtensions.register("aibotassist", "redstone_nodes", AgentCapability.ACTUATION,
            "List, rename or set the six wireless redstone outputs of the active server. Use the node ID from list.",
            "{action:list|rename|set,id?:string,name?:string,outputs?:{north?:0..15,south?,west?,east?,up?,down?}}",
            AgentServerExtensions.Access.PLAYER, p -> true, WirelessRedstone::operate);
    }

    static JsonObject operate(ServerPlayer player, JsonObject args) {
        var rack = SurvivalAccess.active(player);
        var level = player.serverLevel();
        if (rack == null || rack.grade() == 0 || !rack.wireless() || !rack.canOpen(player)
                || !level.mayInteract(player, rack.getBlockPos()) || rack.dataModule() == null)
            throw new IllegalArgumentException("请连接带无线控制器和数据模块的服务器");
        String action = args.has("action") ? args.get("action").getAsString() : "list";
        UUID moduleId = rack.dataModule().dataId();
        if (action.equals("list")) {
            var nodes = new JsonArray();
            for (var pos : List.copyOf(rack.redstoneNodes)) {
                if (!level.hasChunkAt(pos) || !level.mayInteract(player, pos)) continue;
                if (level.getBlockEntity(pos) instanceof WirelessRedstone node && rack.getBlockPos().equals(node.rackPos)) {
                    if (node.belongsTo(rack, moduleId)) nodes.add(node.describe());
                } else if (rack.redstoneNodes.remove(pos)) rack.setChanged();
            }
            var out = AdvancedTools.ok();
            out.add("nodes", nodes);
            return out;
        }
        if (!player.mayBuild() || player.isSpectator() || !args.has("id")) throw new IllegalArgumentException("需要可操作节点 ID");
        var pos = BlockPos.of(Long.parseLong(args.get("id").getAsString()));
        if (!rack.redstoneNodes.contains(pos) || !level.hasChunkAt(pos) || !level.mayInteract(player, pos)
                || !(level.getBlockEntity(pos) instanceof WirelessRedstone node) || !node.belongsTo(rack, moduleId))
            throw new IllegalArgumentException("节点离线或属于其他服务器");
        if (action.equals("rename") && args.has("name")) node.rename(args.get("name").getAsString());
        else if (action.equals("set") && args.get("outputs") instanceof JsonObject updates && !updates.isEmpty()) {
            int[] next = node.outputs.clone();
            for (var entry : updates.entrySet()) {
                var side = Direction.byName(entry.getKey());
                if (side == null || !(entry.getValue() instanceof JsonPrimitive number) || !number.isNumber())
                    throw new IllegalArgumentException("请提供朝向和整数红石强度 0–15");
                int strength;
                try { strength = number.getAsBigDecimal().intValueExact(); }
                catch (ArithmeticException invalid) { throw new IllegalArgumentException("红石强度必须为 0–15 的整数"); }
                if (strength < 0 || strength > 15) throw new IllegalArgumentException("红石强度必须为 0–15 的整数");
                next[side.get3DDataValue()] = strength;
            }
            if (!Arrays.equals(next, node.outputs)) {
                System.arraycopy(next, 0, node.outputs, 0, next.length);
                node.setChanged();
                level.updateNeighborsAt(pos, node.getBlockState().getBlock());
            }
        } else throw new IllegalArgumentException("请输入 list、rename 或 set 和对应参数");
        return node.describe();
    }

    private JsonObject describe() {
        var out = AdvancedTools.ok();
        out.addProperty("id", Long.toString(worldPosition.asLong()));
        out.addProperty("name", label());
        out.addProperty("pos", worldPosition.toShortString());
        var faces = new JsonObject();
        for (var side : Direction.values()) faces.addProperty(side.getName(), outputs[side.get3DDataValue()]);
        out.add("outputs", faces);
        return out;
    }

    static final class NodeBlock extends Block implements EntityBlock {
        NodeBlock(Properties props) { super(props); }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new WirelessRedstone(pos, state); }
        @Override protected boolean isSignalSource(BlockState state) { return true; }
        @Override protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction towardSource) {
            return level.getBlockEntity(pos) instanceof WirelessRedstone node ? node.outputs[towardSource.getOpposite().get3DDataValue()] : 0;
        }
        @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                Player player, InteractionHand hand, BlockHitResult hit) {
            if (!stack.is(StationBlocks.REMOTE.get()) && !(stack.is(Items.NAME_TAG) && stack.has(DataComponents.CUSTOM_NAME)))
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if (player instanceof ServerPlayer user && level.getBlockEntity(pos) instanceof WirelessRedstone node
                    && player.mayBuild() && level.mayInteract(player, pos)) {
                try {
                    if (stack.is(StationBlocks.REMOTE.get())) node.pair(user, stack);
                    else if (node.instance != null) {
                        node.rename(stack.getHoverName().getString());
                        user.displayClientMessage(Component.literal(node.label()), true);
                    }
                } catch (IllegalArgumentException failure) { user.displayClientMessage(Component.literal(failure.getMessage()), true); }
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (level.getBlockEntity(pos) instanceof WirelessRedstone node && !level.isClientSide)
                player.displayClientMessage(Component.translatable(node.instance == null ? "aibotassist.redstone.unpaired" : "aibotassist.redstone.paired", node.label()), true);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!state.is(next.getBlock()) && level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof WirelessRedstone node)
                node.unlink(server);
            super.onRemove(state, level, pos, next, moving);
        }
    }
}

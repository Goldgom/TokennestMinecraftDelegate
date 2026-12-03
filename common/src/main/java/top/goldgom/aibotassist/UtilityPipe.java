package top.goldgom.aibotassist;

import dev.architectury.injectables.annotations.ExpectPlatform;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.*;

/** A cable section routes automatically through every compatible adjacent section. */
public final class UtilityPipe extends DirectionalBlock implements EntityBlock {
    private static final Map<Direction, BooleanProperty> CONNECTIONS = Map.of(
        Direction.NORTH, BlockStateProperties.NORTH,
        Direction.EAST, BlockStateProperties.EAST,
        Direction.SOUTH, BlockStateProperties.SOUTH,
        Direction.WEST, BlockStateProperties.WEST,
        Direction.UP, BlockStateProperties.UP,
        Direction.DOWN, BlockStateProperties.DOWN
    );
    private static final VoxelShape HUB = Block.box(4, 4, 4, 12, 12, 12);
    private static final Map<Direction, VoxelShape> ARMS = Map.of(
        Direction.NORTH, Block.box(4, 4, 0, 12, 12, 4),
        Direction.SOUTH, Block.box(4, 4, 12, 12, 12, 16),
        Direction.WEST, Block.box(0, 4, 4, 4, 12, 12),
        Direction.EAST, Block.box(12, 4, 4, 16, 12, 12),
        Direction.DOWN, Block.box(4, 0, 4, 12, 4, 12),
        Direction.UP, Block.box(4, 12, 4, 12, 16, 12)
    );

    public UtilityPipe(Properties properties) {
        super(properties);
        BlockState state = defaultBlockState().setValue(FACING, Direction.NORTH);
        for (var property : CONNECTIONS.values()) state = state.setValue(property, false);
        registerDefaultState(state);
    }

    @Override protected com.mojang.serialization.MapCodec<? extends DirectionalBlock> codec() {
        return simpleCodec(UtilityPipe::new);
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
        CONNECTIONS.values().forEach(builder::add);
    }

    private static boolean isEnergy(BlockState state) {
        return state.is(StationBlocks.ENERGY_PIPE.get());
    }

    private static boolean isPipe(BlockState state, boolean energy) {
        return state.is(energy ? StationBlocks.ENERGY_PIPE.get() : StationBlocks.ITEM_PIPE.get());
    }

    private static boolean connectsTo(BlockGetter level, BlockPos pos, Direction side, boolean energy) {
        BlockPos adjacent = pos.relative(side);
        BlockState state = level.getBlockState(adjacent);
        if (isPipe(state, energy)) return true;
        if (energy) return canReceiveEnergy(level, adjacent, side.getOpposite());
        Container container = containerAt(level, adjacent);
        return container != null && accessible(container);
    }

    private static BlockState updateConnections(BlockState state, BlockGetter level, BlockPos pos) {
        boolean energy = isEnergy(state);
        for (var entry : CONNECTIONS.entrySet()) {
            state = state.setValue(entry.getValue(), connectsTo(level, pos, entry.getKey(), energy));
        }
        return state;
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState placed = updateConnections(defaultBlockState(), context.getLevel(), context.getClickedPos());
        Direction route = findRoute(context.getLevel(), context.getClickedPos(), isEnergy(placed), null);
        if (route != null) placed = placed.setValue(FACING, route);
        return placed;
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
        if (!level.isClientSide && !old.is(this)) refreshNetwork(level, pos);
    }

    @Override protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                               LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        BlockState updated = updateConnections(state, level, pos);
        Direction route = findRoute(level, pos, isEnergy(updated), null);
        return route == null ? updated : updated.setValue(FACING, route);
    }

    /** Refreshes a small connected cable graph after a placement or removal. */
    private static void refreshNetwork(Level level, BlockPos start) {
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        queue.add(start);
        while (!queue.isEmpty() && visited.size() < 128) {
            BlockPos pos = queue.removeFirst();
            if (!visited.add(pos)) continue;
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof UtilityPipe)) continue;
            BlockState updated = updateConnections(state, level, pos);
            Direction route = findRoute(level, pos, isEnergy(updated), null);
            if (route != null) updated = updated.setValue(FACING, route);
            if (!updated.equals(state)) level.setBlock(pos, updated, 3);
            for (Direction side : Direction.values()) {
                BlockPos adjacent = pos.relative(side);
                if (level.getBlockState(adjacent).getBlock() instanceof UtilityPipe) queue.add(adjacent);
            }
        }
    }

    /** Finds the first step to a compatible endpoint, preferring a real destination. */
    private static Direction findRoute(BlockGetter level, BlockPos origin, boolean energy, ItemStack cargo) {
        Direction fallback = null;
        ArrayDeque<RouteNode> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        for (Direction side : Direction.values()) {
            if (!connectsTo(level, origin, side, energy)) continue;
            queue.add(new RouteNode(origin.relative(side), side));
        }
        while (!queue.isEmpty() && visited.size() < 256) {
            RouteNode node = queue.removeFirst();
            if (!visited.add(node.pos())) continue;
            BlockState state = level.getBlockState(node.pos());
            if (isPipe(state, energy)) {
                for (Direction side : Direction.values()) {
                    BlockPos next = node.pos().relative(side);
                    if (!visited.contains(next))
                        queue.add(new RouteNode(next, node.first()));
                }
                continue;
            }
            boolean endpoint = energy
                ? !level.getBlockState(node.pos()).is(StationBlocks.GENERATOR.get()) && canReceiveEnergy(level, node.pos(), null)
                : isItemDestination(level, node.pos(), cargo);
            if (endpoint) {
                if (!energy && level.getBlockEntity(node.pos()) instanceof StationEntity se
                        && se.getBlockState().is(StationBlocks.EXCHANGE.get())) return node.first();
                if (fallback == null) fallback = node.first();
            }
        }
        return fallback;
    }

    private record RouteNode(BlockPos pos, Direction first) {}

    private static boolean isItemDestination(BlockGetter level, BlockPos pos, ItemStack cargo) {
        Container destination = containerAt(level, pos);
        if (destination == null || !accessible(destination)) return false;
        if (cargo == null || cargo.isEmpty()) return true;
        for (int slot = 0; slot < destination.getContainerSize(); slot++) {
            if (!destination.canPlaceItem(slot, cargo)) continue;
            ItemStack current = destination.getItem(slot);
            if (current.isEmpty() || ItemStack.isSameItemSameComponents(current, cargo)
                    && current.getCount() < Math.min(current.getMaxStackSize(), destination.getMaxStackSize())) return true;
        }
        return destination instanceof StationEntity exchange && exchange.getBlockState().is(StationBlocks.EXCHANGE.get())
            && exchange.claimExchangeQuota(cargo.getCount(), true, true) > 0;
    }

    private static VoxelShape shape(BlockState state) {
        VoxelShape shape = HUB;
        for (var entry : CONNECTIONS.entrySet()) if (state.getValue(entry.getValue())) shape = Shapes.or(shape, ARMS.get(entry.getKey()));
        return shape;
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shape(state);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState rotated = state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
        for (Direction side : Direction.values()) rotated = rotated.setValue(CONNECTIONS.get(rotation.rotate(side)), state.getValue(CONNECTIONS.get(side)));
        return rotated;
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    /** Cables have no interaction screen. A normal right click continues to place/use the held item. */
    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            net.minecraft.world.entity.player.Player player, net.minecraft.world.phys.BlockHitResult hit) {
        return InteractionResult.PASS;
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new StationEntity(pos, state); }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide || type != StationBlocks.ENTITY.get()) return null;
        return (world, pos, current, entity) -> {
            if ((world.getGameTime() & 3) != 0) return;
            var pipe = (StationEntity) entity;
            if (isEnergy(current)) {
                if (pipe.stored() > 0) pushEnergy((ServerLevel) world, pipe);
                return;
            }
            if (!pipe.getItem(0).isEmpty()) pushItems((ServerLevel) world, pipe);
            if (pipe.getItem(0).isEmpty()) pullItems((ServerLevel) world, pipe);
        };
    }

    static void pushEnergy(ServerLevel level, StationEntity source) {
        Direction output = findRoute(level, source.getBlockPos(), true, null);
        if (output == null) return;
        if (source.getBlockState().hasProperty(FACING) && source.getBlockState().getValue(FACING) != output)
            level.setBlock(source.getBlockPos(), source.getBlockState().setValue(FACING, output), 3);
        int sent = offerEnergy(level, source.getBlockPos().relative(output), output.getOpposite(), Math.min(source.stored(), 1024), false);
        if (sent > 0) { source.setTransferredAmount(source.stored() - sent); source.setChanged(); }
    }

    private static void pushItems(ServerLevel level, StationEntity pipe) {
        ItemStack stack = pipe.getItem(0);
        Direction output = findRoute(level, pipe.getBlockPos(), false, stack);
        if (output == null) return;
        if (pipe.getBlockState().getValue(FACING) != output)
            level.setBlock(pipe.getBlockPos(), pipe.getBlockState().setValue(FACING, output), 3);
        BlockPos target = pipe.getBlockPos().relative(output);
        Container destination = HopperBlockEntity.getContainerAt(level, target);
        if (destination == null || !accessible(destination)) return;
        int quota = destination instanceof StationEntity exchange && exchange.getBlockState().is(StationBlocks.EXCHANGE.get())
            ? exchange.claimExchangeQuota(stack.getCount(), true, true) : stack.getCount();
        if (quota <= 0) return;
        ItemStack remainder = HopperBlockEntity.addItem(pipe, destination, stack.copyWithCount(quota), output.getOpposite());
        int moved = quota - remainder.getCount();
        if (moved > 0 && destination instanceof StationEntity exchange && exchange.getBlockState().is(StationBlocks.EXCHANGE.get()))
            exchange.claimExchangeQuota(moved, true, false);
        pipe.setItem(0, moved == stack.getCount() ? ItemStack.EMPTY : stack.copyWithCount(stack.getCount() - moved));
        if (moved > 0) destination.setChanged();
    }

    private static void pullItems(ServerLevel level, StationEntity pipe) {
        for (Direction side : Direction.values()) {
            BlockPos sourcePos = pipe.getBlockPos().relative(side);
            Container source = HopperBlockEntity.getContainerAt(level, sourcePos);
            if (source == null || !accessible(source)) continue;
            if (source instanceof StationEntity exchange && exchange.getBlockState().is(StationBlocks.EXCHANGE.get())) continue;
            int[] slots = source instanceof WorldlyContainer sided ? sided.getSlotsForFace(side.getOpposite())
                : java.util.stream.IntStream.range(0, source.getContainerSize()).toArray();
            for (int slot : slots) {
                ItemStack stack = source.getItem(slot);
                if (stack.isEmpty() || !source.canTakeItem(pipe, slot, stack)
                        || source instanceof WorldlyContainer sided && !sided.canTakeItemThroughFace(slot, stack, side.getOpposite())) continue;
                ItemStack taken = source.removeItem(slot, Math.min(16, stack.getCount()));
                if (!taken.isEmpty()) {
                    pipe.setItem(0, taken);
                    source.setChanged();
                    return;
                }
            }
        }
    }

    private static boolean accessible(Container container) {
        return !(container instanceof StationEntity se) || se.getBlockState().is(StationBlocks.EXCHANGE.get())
            || se.getBlockState().is(StationBlocks.ITEM_PIPE.get()) || se.getBlockState().is(StationBlocks.GENERATOR.get());
    }

    private static Container containerAt(BlockGetter level, BlockPos pos) {
        if (level instanceof Level live) return HopperBlockEntity.getContainerAt(live, pos);
        return level.getBlockEntity(pos) instanceof Container container ? container : null;
    }

    @ExpectPlatform public static boolean canReceiveEnergy(BlockGetter level, BlockPos target, Direction face) { throw new AssertionError(); }
    @ExpectPlatform public static int offerEnergy(ServerLevel level, BlockPos target, Direction face, int amount, boolean simulate) { throw new AssertionError(); }

    @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && state.is(StationBlocks.ITEM_PIPE.get()) && level.getBlockEntity(pos) instanceof StationEntity pipe)
            Containers.dropContents(level, pos, pipe);
        super.onRemove(state, level, pos, next, moving);
        if (!level.isClientSide) refreshNetwork(level, pos);
    }
}

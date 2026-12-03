package top.goldgom.aibotassist;

import dev.architectury.injectables.annotations.ExpectPlatform;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class WaterTransport extends Block implements EntityBlock {
    private static final Map<Direction, BooleanProperty> PROPS = Map.of(
        Direction.NORTH, BlockStateProperties.NORTH,
        Direction.EAST,  BlockStateProperties.EAST,
        Direction.SOUTH, BlockStateProperties.SOUTH,
        Direction.WEST,  BlockStateProperties.WEST,
        Direction.UP,    BlockStateProperties.UP,
        Direction.DOWN,  BlockStateProperties.DOWN
    );
    private static final VoxelShape PIPE_HUB = Block.box(4, 4, 4, 12, 12, 12);
    private static final Map<Direction, VoxelShape> PIPE_ARMS = Map.of(
        Direction.NORTH, Block.box(4, 4, 0, 12, 12, 4),
        Direction.SOUTH, Block.box(4, 4, 12, 12, 12, 16),
        Direction.WEST,  Block.box(0, 4, 4, 4, 12, 12),
        Direction.EAST,  Block.box(12, 4, 4, 16, 12, 12),
        Direction.DOWN,  Block.box(4, 0, 4, 12, 4, 12),
        Direction.UP,    Block.box(4, 12, 4, 12, 16, 12)
    );
    private static final VoxelShape PUMP_HOUSING = Block.box(2, 2, 2, 14, 14, 14);

    WaterTransport(Properties properties) {
        super(properties);
        BlockState base = defaultBlockState().setValue(BlockStateProperties.FACING, Direction.NORTH);
        for (var prop : PROPS.values()) base = base.setValue(prop, false);
        registerDefaultState(base.setValue(BlockStateProperties.SOUTH, true));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.FACING);
        PROPS.values().forEach(builder::add);
    }

    private boolean pipeConnects(BlockGetter level, BlockPos pos, Direction side, Direction out) {
        BlockPos np = pos.relative(side);
        BlockState nb = level.getBlockState(np);
        if (nb.getBlock() instanceof WaterTransport) {
            if (nb.is(StationBlocks.PIPE.get())) return true;
            Direction nbOut = nb.getValue(BlockStateProperties.FACING);
            return nbOut == side.getOpposite() || (nb.is(StationBlocks.PUMP.get()) && nbOut == side);
        }
        if (nb.is(StationBlocks.COOLANT.get())) return true;
        if (nb.is(StationBlocks.TERMINAL.get()) || nb.is(StationBlocks.POWER.get())) return false;
        return canConnectFluid(level, np, side.getOpposite());
    }

    BlockState updateConnections(BlockState state, BlockGetter level, BlockPos pos) {
        if (!state.is(StationBlocks.PIPE.get())) return state;
        Direction out = state.getValue(BlockStateProperties.FACING);
        BlockState updated = state;
        for (var entry : PROPS.entrySet()) {
            boolean conn = pipeConnects(level, pos, entry.getKey(), out);
            updated = updated.setValue(entry.getValue(), conn);
        }
        return updated;
    }

    private Direction findOutput(BlockGetter level, BlockPos origin) {
        ArrayDeque<Route> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        for (Direction side : Direction.values()) {
            if (pipeConnects(level, origin, side, Direction.NORTH)) queue.add(new Route(origin.relative(side), side));
        }
        while (!queue.isEmpty() && visited.size() < 256) {
            Route route = queue.removeFirst();
            if (!visited.add(route.pos())) continue;
            BlockState state = level.getBlockState(route.pos());
            if (state.is(StationBlocks.PIPE.get())) {
                for (Direction side : Direction.values()) {
                    BlockPos next = route.pos().relative(side);
                    if (!visited.contains(next))
                        queue.add(new Route(next, route.first()));
                }
                continue;
            }
            if (isFluidDestination(level, route.pos(), route.first().getOpposite()))
                return route.first();
        }
        return null;
    }

    private boolean isFluidDestination(BlockGetter level, BlockPos pos, Direction side) {
        BlockState state = level.getBlockState(pos);
        if (state.is(StationBlocks.COOLANT.get())) return true;
        if (state.is(StationBlocks.EXTRACTOR.get())) return false;
        if (state.getBlock() instanceof WaterTransport && level.getBlockEntity(pos) instanceof StationEntity machine)
            return machine.fluidFace(side, true);
        return canConnectFluid(level, pos, side);
    }

    private record Route(BlockPos pos, Direction first) {}

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState placed = defaultBlockState().setValue(BlockStateProperties.FACING, context.getNearestLookingDirection());
        placed = updateConnections(placed, context.getLevel(), context.getClickedPos());
        Direction output = findOutput(context.getLevel(), context.getClickedPos());
        return output == null ? placed : placed.setValue(BlockStateProperties.FACING, output);
    }

    @Override protected BlockState updateShape(BlockState state, Direction dir, BlockState neighbor,
                                               LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        BlockState updated = updateConnections(state, level, pos);
        Direction output = findOutput(level, pos);
        return output == null ? updated : updated.setValue(BlockStateProperties.FACING, output);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction out = state.getValue(BlockStateProperties.FACING);
        if (state.is(StationBlocks.PIPE.get())) {
            VoxelShape shape = Shapes.or(PIPE_HUB, PIPE_ARMS.get(out));
            for (var entry : PROPS.entrySet()) {
                if (state.getValue(entry.getValue())) shape = Shapes.or(shape, PIPE_ARMS.get(entry.getKey()));
            }
            return shape;
        }
        if (state.is(StationBlocks.EXTRACTOR.get())) {
            return Shapes.or(PUMP_HOUSING, PIPE_ARMS.get(Direction.DOWN), PIPE_ARMS.get(out));
        }
        return Shapes.or(PUMP_HOUSING, PIPE_ARMS.get(out.getOpposite()), PIPE_ARMS.get(out));
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        BlockState r = state.setValue(BlockStateProperties.FACING, rotation.rotate(state.getValue(BlockStateProperties.FACING)));
        for (Direction d : Direction.Plane.HORIZONTAL) {
            r = r.setValue(PROPS.get(rotation.rotate(d)), state.getValue(PROPS.get(d)));
        }
        return r;
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(BlockStateProperties.FACING)));
    }

    @Override protected net.minecraft.world.InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
            net.minecraft.world.entity.player.Player player, net.minecraft.world.phys.BlockHitResult hit) {
        return state.is(StationBlocks.PIPE.get()) ? net.minecraft.world.InteractionResult.PASS : UtilityDevice.open(level,pos,player);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new StationEntity(pos, state); }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
        if (!level.isClientSide) {
            if (state.is(StationBlocks.PIPE.get()) && !old.is(this)) {
                BlockState updated = updateConnections(state, level, pos);
                if (updated != state) level.setBlock(pos, updated, 3);
            }
            level.scheduleTick(pos, this, 5);
        }
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        level.scheduleTick(pos, this, 5);
        if (!(level.getBlockEntity(pos) instanceof StationEntity tank)
                || !state.is(StationBlocks.PIPE.get()) && tank.devicePaused()) return;
        Direction out = state.getValue(BlockStateProperties.FACING);
        if (state.is(StationBlocks.PIPE.get())) {
            Direction automatic = findOutput(level, pos);
            if (automatic != null && automatic != out) {
                state = state.setValue(BlockStateProperties.FACING, automatic);
                level.setBlock(pos, state, 3);
                out = automatic;
            }
            if (!pipeConnects(level, pos, out, out)) return;
        }
        if (state.is(StationBlocks.EXTRACTOR.get())) {
            BlockPos below = pos.below();
            var source = level.getBlockState(below);
            // Leave hot sources in the basin until they cool, so a single basin can recirculate water.
            if (source.is(Blocks.WATER) && source.getFluidState().isSource() && tank.accepts(false)
                && tank.fluidRoom() >= StationEntity.BUCKET && level.setBlockAndUpdate(below, Blocks.AIR.defaultBlockState()))
                tank.changeFluid(false, StationEntity.BUCKET);
        } else if (state.is(StationBlocks.PUMP.get()) && tank.fluidRoom() > 0) {
            transfer(level, pos, out.getOpposite(), true);
        }
        BlockPos destination = pos.relative(out);
        if (!level.hasChunkAt(destination)) return;
        if (state.is(StationBlocks.PUMP.get()) && level.isEmptyBlock(destination)) {
            boolean hot = tank.fluid(true) >= StationEntity.BUCKET;
            if ((hot || tank.fluid(false) >= StationEntity.BUCKET) && !level.dimensionType().ultraWarm()
                && level.setBlockAndUpdate(destination, hot ? HotWater.BLOCK.get().defaultBlockState() : Blocks.WATER.defaultBlockState()))
                tank.changeFluid(hot, -StationEntity.BUCKET);
        } else if (tank.fluid(true) + tank.fluid(false) > 0) transfer(level, pos, out, false);
    }

    @ExpectPlatform
    public static void transfer(ServerLevel level, BlockPos pos, Direction side, boolean pull) { throw new AssertionError(); }

    @ExpectPlatform
    public static boolean canConnectFluid(BlockGetter level, BlockPos pos, Direction side) { throw new AssertionError(); }
}

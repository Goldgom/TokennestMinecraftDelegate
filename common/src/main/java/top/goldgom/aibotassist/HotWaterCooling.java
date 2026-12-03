package top.goldgom.aibotassist;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class HotWaterCooling {
    public static final int BASE_COOL_RATE = 12;
    public static final int HEAT_SINK_BONUS = 36;
    public static final int MAX_PROGRESS = 4800; // 400 ticks (20s) at BASE_COOL_RATE; 100 ticks (5s) next to heat sinks.
    public static final int TICK_INTERVAL = 5;
    static final int ULTRA_WARM_HEAT = 6;
    private static final Direction[] DIRECTIONS = Direction.values();

    private HotWaterCooling() {}

    public static int ageForProgress(int progress) {
        if (progress <= 0) return 0;
        if (progress >= MAX_PROGRESS) return 3;
        return Math.min(3, (progress * 4) / MAX_PROGRESS);
    }

    public static int progressForAge(int age) {
        return Math.clamp(age, 0, 3) * (MAX_PROGRESS / 4);
    }

    static int componentCoolingRate(long totalLocalRate, int cellCount, int sourceCount) {
        if (totalLocalRate == 0) return 0;
        // Larger pools retain more heat. Flowing cells contribute exposure to heat and ice.
        double averageRate = (double) totalLocalRate / cellCount;
        return Math.max(1, (int) Math.round(averageRate / Math.sqrt(sourceCount)));
    }

    public static int netCoolingRate(boolean hasHeatSink, int totalHeat) {
        int sink = BASE_COOL_RATE + (hasHeatSink ? HEAT_SINK_BONUS : 0);
        return Math.max(0, sink - Math.max(0, totalHeat));
    }

    public static int heatContribution(BlockState state, boolean activeThermalGenerator, int manhattanDist) {
        if (manhattanDist <= 0 || manhattanDist > 3 || state == null) return 0;
        if (state.hasProperty(BlockStateProperties.LIT) && !state.getValue(BlockStateProperties.LIT)) {
            return 0;
        }
        if (isStrongHeatSource(state, activeThermalGenerator)) {
            return switch (manhattanDist) {
                case 1 -> 12;
                case 2 -> 6;
                case 3 -> 3;
                default -> 0;
            };
        }
        if (isWeakHeatSource(state)) {
            return switch (manhattanDist) {
                case 1 -> 4;
                case 2 -> 2;
                default -> 0;
            };
        }
        return 0;
    }

    private static boolean isStrongHeatSource(BlockState state, boolean activeThermalGenerator) {
        if (activeThermalGenerator) return true;
        if (state.is(HotWater.HEAT_SOURCES)) return true;
        return state.is(Blocks.LAVA)
            || state.is(Blocks.LAVA_CAULDRON)
            || state.is(Blocks.MAGMA_BLOCK)
            || state.is(BlockTags.FIRE)
            || state.getBlock() instanceof BaseFireBlock
            || (state.getBlock() instanceof CampfireBlock && state.hasProperty(BlockStateProperties.LIT) && state.getValue(BlockStateProperties.LIT))
            || (state.getBlock() instanceof AbstractFurnaceBlock && state.hasProperty(BlockStateProperties.LIT) && state.getValue(BlockStateProperties.LIT));
    }

    private static boolean isWeakHeatSource(BlockState state) {
        if (state.is(HotWater.WEAK_HEAT_SOURCES)) return true;
        return state.is(Blocks.TORCH)
            || state.is(Blocks.WALL_TORCH)
            || state.is(Blocks.SOUL_TORCH)
            || state.is(Blocks.SOUL_WALL_TORCH)
            || state.is(Blocks.LANTERN)
            || state.is(Blocks.SOUL_LANTERN)
            || state.is(Blocks.JACK_O_LANTERN)
            || ((state.getBlock() instanceof AbstractCandleBlock || state.is(BlockTags.CANDLES) || state.is(BlockTags.CANDLE_CAKES))
                && state.hasProperty(BlockStateProperties.LIT) && state.getValue(BlockStateProperties.LIT));
    }

    static void onFluidPlaced(ServerLevel level, BlockPos pos) {
        HotWaterCoolingData.get(level).setSource(pos.asLong(), 0);
    }

    static void onFluidRemoved(ServerLevel level, BlockPos pos) {
        HotWaterCoolingData.get(level).removeSource(pos.asLong());
    }

    static void onSourceRegenerated(LevelAccessor world, BlockPos pos) {
        if (!(world instanceof ServerLevel level) || !HotWater.isHotWaterSource(level.getFluidState(pos))) return;
        HotWaterCoolingData data = HotWaterCoolingData.get(level);
        int totalProgress = 0;
        int neighbors = 0;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = pos.relative(direction);
            BlockState state = level.getBlockState(neighbor);
            if (!state.is(HotWater.BLOCK.get()) || !state.getFluidState().isSource()) continue;
            int progress = data.getSource(neighbor.asLong());
            totalProgress += progress >= 0 ? progress : progressForAge(state.getValue(HotWater.CoolingWaterBlock.COOLING_AGE));
            neighbors++;
        }
        // Regenerating a source should not reheat an established pool.
        if (neighbors > 0) data.setSource(pos.asLong(), totalProgress / neighbors);
    }

    static void ensureTracked(ServerLevel level, BlockPos pos, BlockState state) {
        if (!state.is(HotWater.BLOCK.get()) || !state.getFluidState().isSource()) return;
        HotWaterCoolingData data = HotWaterCoolingData.get(level);
        long key = pos.asLong();
        if (data.getSource(key) < 0) {
            int age = state.getValue(HotWater.CoolingWaterBlock.COOLING_AGE);
            data.setSource(key, progressForAge(age));
        }
    }

    static void onCauldronPlaced(ServerLevel level, BlockPos pos) {
        HotWaterCoolingData.get(level).setCauldron(pos.asLong(), 0);
    }

    static void onCauldronRemoved(ServerLevel level, BlockPos pos) {
        HotWaterCoolingData.get(level).removeCauldron(pos.asLong());
    }

    static void onCauldronBottleAdded(ServerLevel level, BlockPos pos, int oldLevel) {
        HotWaterCoolingData data = HotWaterCoolingData.get(level);
        long key = pos.asLong();
        int oldProgress = Math.max(0, data.getCauldron(key));
        int nextLevel = Math.max(1, oldLevel + 1);
        int mixed = (oldProgress * Math.max(0, oldLevel)) / nextLevel;
        data.setCauldron(key, mixed);
    }

    static void onCauldronBucketFilled(ServerLevel level, BlockPos pos, int oldLevel) {
        HotWaterCoolingData data = HotWaterCoolingData.get(level);
        long key = pos.asLong();
        int oldProgress = Math.max(0, data.getCauldron(key));
        int mixed = (oldProgress * Math.max(0, oldLevel)) / LayeredCauldronBlock.MAX_FILL_LEVEL;
        data.setCauldron(key, mixed);
    }

    public static int getSourceProgress(ServerLevel level, BlockPos pos) {
        return HotWaterCoolingData.get(level).getSource(pos.asLong());
    }

    public static int getCauldronProgress(ServerLevel level, BlockPos pos) {
        return HotWaterCoolingData.get(level).getCauldron(pos.asLong());
    }

    static void tick(ServerLevel level) {
        HotWaterCoolingData data = HotWaterCoolingData.get(level);
        if (data.isEmpty()) return;

        tickFluidComponents(level, data);
        tickCauldrons(level, data);
    }

    private static void tickFluidComponents(ServerLevel level, HotWaterCoolingData data) {
        long[] keys = data.sourceKeys();
        if (keys.length == 0) return;

        LongSet visited = new LongOpenHashSet();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        for (long startLong : keys) {
            if (visited.contains(startLong)) continue;
            BlockPos startPos = BlockPos.of(startLong);
            if (!level.isLoaded(startPos) || !level.shouldTickBlocksAt(startPos)) continue;

            BlockState startState = level.getBlockState(startPos);
            if (!startState.is(HotWater.BLOCK.get()) || !startState.getFluidState().isSource()) {
                data.removeSource(startLong);
                continue;
            }

            List<BlockPos> allBlocks = new ArrayList<>();
            List<BlockPos> sourceBlocks = new ArrayList<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();

            visited.add(startLong);
            queue.add(startPos);

            long sumRate = 0;
            while (!queue.isEmpty()) {
                BlockPos current = queue.poll();
                BlockState curState = level.getBlockState(current);

                allBlocks.add(current);
                if (curState.getFluidState().isSource()) {
                    sourceBlocks.add(current);
                }

                sumRate += computeLocalRate(level, current, cursor);
                for (Direction dir : DIRECTIONS) {
                    cursor.setWithOffset(current, dir);
                    long nLong = cursor.asLong();
                    if (visited.contains(nLong)) continue;
                    if (!level.isLoaded(cursor) || !level.shouldTickBlocksAt(cursor)) continue;
                    if (level.getBlockState(cursor).is(HotWater.BLOCK.get())) {
                        visited.add(nLong);
                        queue.add(cursor.immutable());
                    }
                }
            }

            long sumProgress = 0;
            for (BlockPos sp : sourceBlocks) {
                long spLong = sp.asLong();
                int p = data.getSource(spLong);
                if (p < 0) {
                    BlockState s = level.getBlockState(sp);
                    p = progressForAge(s.getValue(HotWater.CoolingWaterBlock.COOLING_AGE));
                }
                sumProgress += p;
            }

            int sharedProgress = (int) (sumProgress / sourceBlocks.size());
            int componentRate = componentCoolingRate(sumRate, allBlocks.size(), sourceBlocks.size());

            int nextProgress = Math.min(MAX_PROGRESS, sharedProgress + componentRate * TICK_INTERVAL);

            if (nextProgress >= MAX_PROGRESS) {
                for (BlockPos bp : allBlocks) {
                    data.removeSource(bp.asLong());
                    BlockState bs = level.getBlockState(bp);
                    if (!bs.is(HotWater.BLOCK.get())) continue;
                    if (bs.getFluidState().isSource()) {
                        level.setBlockAndUpdate(bp, Blocks.WATER.defaultBlockState());
                    } else {
                        int lvl = bs.getValue(LiquidBlock.LEVEL);
                        level.setBlockAndUpdate(bp, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, lvl));
                    }
                }
            } else {
                int targetAge = ageForProgress(nextProgress);
                for (BlockPos sp : sourceBlocks) {
                    data.setSource(sp.asLong(), nextProgress);
                }
                for (BlockPos bp : allBlocks) {
                    BlockState bs = level.getBlockState(bp);
                    if (bs.is(HotWater.BLOCK.get()) && bs.getValue(HotWater.CoolingWaterBlock.COOLING_AGE) != targetAge) {
                        level.setBlock(bp, bs.setValue(HotWater.CoolingWaterBlock.COOLING_AGE, targetAge), 2);
                    }
                }
            }
        }
    }

    private static void tickCauldrons(ServerLevel level, HotWaterCoolingData data) {
        long[] keys = data.cauldronKeys();
        if (keys.length == 0) return;

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (long cLong : keys) {
            BlockPos pos = BlockPos.of(cLong);
            if (!level.isLoaded(pos) || !level.shouldTickBlocksAt(pos)) continue;

            BlockState state = level.getBlockState(pos);
            if (!state.is(HotWater.CAULDRON.get())) {
                data.removeCauldron(cLong);
                continue;
            }

            int cur = Math.max(0, data.getCauldron(cLong));
            int rate = computeLocalRate(level, pos, cursor);
            if (rate <= 0) continue;

            int next = cur + rate * TICK_INTERVAL;
            if (next >= MAX_PROGRESS) {
                int fillLevel = state.getValue(LayeredCauldronBlock.LEVEL);
                data.removeCauldron(cLong);
                level.setBlockAndUpdate(pos, Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, fillLevel));
            } else {
                data.setCauldron(cLong, next);
            }
        }
    }

    public static int computeLocalRate(ServerLevel level, BlockPos center) {
        return computeLocalRate(level, center, new BlockPos.MutableBlockPos());
    }

    private static int computeLocalRate(ServerLevel level, BlockPos center, BlockPos.MutableBlockPos cursor) {
        boolean hasHeatSink = false;
        for (Direction dir : DIRECTIONS) {
            cursor.setWithOffset(center, dir);
            if (level.isLoaded(cursor) && level.getBlockState(cursor).is(HotWater.HEAT_SINKS)) {
                hasHeatSink = true;
                break;
            }
        }

        int totalHeat = level.dimensionType().ultraWarm() ? ULTRA_WARM_HEAT : 0;
        int cx = center.getX(), cy = center.getY(), cz = center.getZ();
        for (int dx = -3; dx <= 3; dx++) {
            int yRange = 3 - Math.abs(dx);
            for (int dy = -yRange; dy <= yRange; dy++) {
                int zRange = yRange - Math.abs(dy);
                for (int dz = -zRange; dz <= zRange; dz++) {
                    int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (manhattan == 0) continue;
                    cursor.set(cx + dx, cy + dy, cz + dz);
                    if (!level.isLoaded(cursor)) continue;
                    BlockState bs = level.getBlockState(cursor);
                    boolean activeGen = bs.is(StationBlocks.GENERATOR.get())
                        && level.getBlockEntity(cursor) instanceof StationEntity se
                        && se.burnTicks() > 0
                        && !se.devicePaused();
                    totalHeat += heatContribution(bs, activeGen, manhattan);
                }
            }
        }
        return netCoolingRate(hasHeatSink, totalHeat);
    }
}

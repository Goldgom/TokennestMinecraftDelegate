package top.goldgom.aibotassist;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.LevelWriter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class StationEntity extends BaseContainerBlockEntity {
    public record PartSpec(int side, int up, int depth, Block block, Direction outward) {}

    private NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
    // Fluid amounts are in Fabric droplets (81 per mB). NeoForge converts only whole mB.
    public static final int BUCKET = 81000;
    static final int SUBAGENT_SLOT = 9;
    private static final net.minecraft.tags.TagKey<Item> EXECUTOR_TOOLS = net.minecraft.tags.TagKey.create(
        net.minecraft.core.registries.Registries.ITEM, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("aibotassist", "executor_tools"));
    private int stored;
    private int water, hotWater;
    private long poweredUntil;
    private int billedUnits;
    private int burnTicks;
    private java.util.UUID dataUuid;
    long election;
    private int paidGrade;
    private BlockPos linkedServer;
    final java.util.Set<BlockPos> redstoneNodes = new java.util.LinkedHashSet<>();

    private long ioWindowSec = -1L;
    private int ioInUsed;
    private int ioOutUsed;

    private int visualGrade;
    private boolean visualOnline;
    private boolean visualWorking;
    private String screenModel = "";
    private int visualLoadPct;
    private boolean visualWireless;
    private long workingUntil;
    private int clientLastFormedGrade = -1;

    public record PortCounts(int power, int coolant, int exchange, int dataInterface) {
        public int total() { return power + coolant + exchange + dataInterface; }
        public boolean meets(WorkstationRules.PortRule rule) {
            return power >= rule.minPower()
                && coolant >= rule.minCoolant()
                && exchange >= rule.minExchange()
                && total() <= rule.maxTotalPorts();
        }
    }

    public StationEntity(BlockPos pos, BlockState state) { super(StationBlocks.ENTITY.get(), pos, state); }

    public static Direction frontOf(BlockState state) {
        return state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
            ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
            : Direction.NORTH;
    }

    public static BlockPos offset(BlockPos terminalPos, Direction front, int side, int up, int depth) {
        Direction portSide = front.getCounterClockWise();
        Direction back = front.getOpposite();
        return terminalPos.relative(portSide, side).above(up).relative(back, depth);
    }

    public static BlockPos powerPos(BlockPos terminalPos, Direction front) {
        return offset(terminalPos, front, 2, 0, 1);
    }

    public static BlockPos coolantPos(BlockPos terminalPos, Direction front) {
        return offset(terminalPos, front, 2, 1, 2);
    }

    public static BlockPos wirelessPos(BlockPos terminalPos, Direction front) {
        return offset(terminalPos, front, 0, 3, 1);
    }

    public static BlockPos executorPowerPos(BlockPos execPos, Direction front) {
        return offset(execPos, front, 2, 0, 1);
    }

    public static BlockPos executorExchangePos(BlockPos execPos, Direction front) {
        return offset(execPos, front, -2, 0, 1);
    }

    public static BlockPos executorWirelessPos(BlockPos execPos, Direction front) {
        return offset(execPos, front, 0, 3, 2);
    }

    /** Form I: 5x4x4 Non-Rectangular Astral Prism Compute Tower (45 blocks · 100 U). */
    public static List<PartSpec> blueprint(Direction front) {
        Direction portSide = front.getCounterClockWise();
        Direction otherSide = front.getClockWise();
        Direction back = front.getOpposite();
        return List.of(
            // Layer y=0 (16 blocks): Cruciform Base, Recessed Operator Console & Lateral Outrigger Pods
            new PartSpec(-1, 0, 0, StationBlocks.COMPUTE.get(), front),
            new PartSpec( 0, 0, 0, StationBlocks.TERMINAL.get(), front),
            new PartSpec( 1, 0, 0, StationBlocks.COMPUTE.get(), front),
            new PartSpec(-2, 0, 1, StationBlocks.EXCHANGE.get(), otherSide),
            new PartSpec(-1, 0, 1, StationBlocks.CASING.get(), front),
            new PartSpec( 0, 0, 1, StationBlocks.MEMORY_VAULT.get(), front),
            new PartSpec( 1, 0, 1, StationBlocks.CASING.get(), front),
            new PartSpec( 2, 0, 1, StationBlocks.POWER.get(), portSide),
            new PartSpec(-2, 0, 2, StationBlocks.COLUMN.get(), otherSide),
            new PartSpec(-1, 0, 2, StationBlocks.MEMORY_VAULT.get(), back),
            new PartSpec( 0, 0, 2, StationBlocks.NEURAL_BUS.get(), back),
            new PartSpec( 1, 0, 2, StationBlocks.MEMORY_VAULT.get(), back),
            new PartSpec( 2, 0, 2, StationBlocks.COLUMN.get(), portSide),
            new PartSpec(-1, 0, 3, StationBlocks.CASING.get(), back),
            new PartSpec( 0, 0, 3, StationBlocks.COMPUTE.get(), back),
            new PartSpec( 1, 0, 3, StationBlocks.CASING.get(), back),

            // Layer y=1 (16 blocks): Twin-Core Panoramic Chamber & Finned Radiator Outriggers
            new PartSpec(-1, 1, 0, StationBlocks.COLUMN.get(), front),
            new PartSpec( 0, 1, 0, StationBlocks.GLASS.get(), front),
            new PartSpec( 1, 1, 0, StationBlocks.COLUMN.get(), front),
            new PartSpec(-2, 1, 1, StationBlocks.COLUMN.get(), otherSide),
            new PartSpec(-1, 1, 1, StationBlocks.GLASS.get(), otherSide),
            new PartSpec( 0, 1, 1, StationBlocks.CORE.get(), front),
            new PartSpec( 1, 1, 1, StationBlocks.GLASS.get(), portSide),
            new PartSpec( 2, 1, 1, StationBlocks.COLUMN.get(), portSide),
            new PartSpec(-2, 1, 2, StationBlocks.CASING.get(), otherSide),
            new PartSpec(-1, 1, 2, StationBlocks.COMPUTE.get(), otherSide),
            new PartSpec( 0, 1, 2, StationBlocks.CORE.get(), back),
            new PartSpec( 1, 1, 2, StationBlocks.COMPUTE.get(), portSide),
            new PartSpec( 2, 1, 2, StationBlocks.COOLANT.get(), portSide),
            new PartSpec(-1, 1, 3, StationBlocks.COLUMN.get(), back),
            new PartSpec( 0, 1, 3, StationBlocks.GLASS.get(), back),
            new PartSpec( 1, 1, 3, StationBlocks.COLUMN.get(), back),

            // Layer y=2 (10 blocks): Stepped Upper Neural Deck & Cantilevered Rear Cryo-Fin
            new PartSpec(-1, 2, 0, StationBlocks.NEURAL_BUS.get(), front),
            new PartSpec( 0, 2, 0, StationBlocks.MANAGEMENT.get(), front),
            new PartSpec( 1, 2, 0, StationBlocks.NEURAL_BUS.get(), front),
            new PartSpec(-1, 2, 1, StationBlocks.DATA_MODULE.get(), otherSide),
            new PartSpec( 0, 2, 1, StationBlocks.GLASS.get(), front),
            new PartSpec( 1, 2, 1, StationBlocks.CASING.get(), portSide),
            new PartSpec(-1, 2, 2, StationBlocks.CASING.get(), back),
            new PartSpec( 0, 2, 2, StationBlocks.NEURAL_BUS.get(), back),
            new PartSpec( 1, 2, 2, StationBlocks.CASING.get(), back),
            new PartSpec( 0, 2, 3, StationBlocks.CRYO_CONDENSER.get(), back),

            // Layer y=3 (3 blocks): Twin Dorsal Spire Horns flanking (0,3,1) Wireless Mount & Cryo Crown
            new PartSpec(-1, 3, 1, StationBlocks.COLUMN.get(), front),
            new PartSpec( 1, 3, 1, StationBlocks.COLUMN.get(), front),
            new PartSpec( 0, 3, 2, StationBlocks.CRYO_CONDENSER.get(), back)
        );
    }

    /** Form II Additions: 7x5x5 Swept-Gull-Wing Neural Matrix (+31 = 76 blocks · 400 U). */
    public static List<PartSpec> tier2Additions(Direction front) {
        Direction portSide = front.getCounterClockWise();
        Direction otherSide = front.getClockWise();
        Direction back = front.getOpposite();
        return List.of(
            // Left Swept Gull-Wing (floating forward wingtip at side=-3, depth=2; angled rear strut at depth=3..4)
            new PartSpec(-2, 2, 1, StationBlocks.NEURAL_BUS.get(), otherSide),
            new PartSpec(-2, 2, 2, StationBlocks.COLUMN.get(), otherSide),
            new PartSpec(-2, 0, 3, StationBlocks.EXCHANGE.get(), otherSide),
            new PartSpec(-2, 1, 3, StationBlocks.COMPUTE.get(), otherSide),
            new PartSpec(-2, 2, 3, StationBlocks.NEURAL_BUS.get(), otherSide),
            new PartSpec(-3, 1, 2, StationBlocks.COLUMN.get(), otherSide),
            new PartSpec(-3, 2, 2, StationBlocks.GLASS.get(), otherSide),
            new PartSpec(-3, 0, 3, StationBlocks.CASING.get(), otherSide),
            new PartSpec(-3, 1, 3, StationBlocks.COMPUTE.get(), otherSide),
            new PartSpec(-3, 2, 3, StationBlocks.CRYO_CONDENSER.get(), otherSide),
            new PartSpec(-3, 1, 4, StationBlocks.COLUMN.get(), back),

            // Right Swept Gull-Wing (symmetric)
            new PartSpec( 2, 2, 1, StationBlocks.NEURAL_BUS.get(), portSide),
            new PartSpec( 2, 2, 2, StationBlocks.COLUMN.get(), portSide),
            new PartSpec( 2, 0, 3, StationBlocks.POWER.get(), portSide),
            new PartSpec( 2, 1, 3, StationBlocks.COMPUTE.get(), portSide),
            new PartSpec( 2, 2, 3, StationBlocks.NEURAL_BUS.get(), portSide),
            new PartSpec( 3, 1, 2, StationBlocks.COLUMN.get(), portSide),
            new PartSpec( 3, 2, 2, StationBlocks.GLASS.get(), portSide),
            new PartSpec( 3, 0, 3, StationBlocks.CASING.get(), portSide),
            new PartSpec( 3, 1, 3, StationBlocks.COMPUTE.get(), portSide),
            new PartSpec( 3, 2, 3, StationBlocks.CRYO_CONDENSER.get(), portSide),
            new PartSpec( 3, 1, 4, StationBlocks.COLUMN.get(), back),

            // Rear Matrix Spine & 5th-Story Singularity Arch
            new PartSpec(-1, 2, 3, StationBlocks.COOLANT.get(), back),
            new PartSpec( 1, 2, 3, StationBlocks.CASING.get(), back),
            new PartSpec( 0, 0, 4, StationBlocks.MEMORY_VAULT.get(), back),
            new PartSpec(-1, 1, 4, StationBlocks.GLASS.get(), back),
            new PartSpec( 0, 1, 4, StationBlocks.CORE.get(), back),
            new PartSpec( 1, 1, 4, StationBlocks.GLASS.get(), back),
            new PartSpec( 0, 2, 4, StationBlocks.NEURAL_BUS.get(), back),
            new PartSpec( 0, 3, 3, StationBlocks.COMPUTE.get(), back),
            new PartSpec( 0, 4, 2, StationBlocks.CORE.get(), front)
        );
    }

    /** Form III Additions: 7x6x6 Celestial Singularity Supercomputer Cathedral (+36 = 112 blocks · 1600 U). */
    public static List<PartSpec> tier3Additions(Direction front) {
        Direction portSide = front.getCounterClockWise();
        Direction otherSide = front.getClockWise();
        Direction back = front.getOpposite();
        return List.of(
            // Twin Rear Cryo-Reactor Towers (depth = 4)
            new PartSpec(-2, 0, 4, StationBlocks.POWER.get(), back),
            new PartSpec(-1, 0, 4, StationBlocks.MEMORY_VAULT.get(), back),
            new PartSpec( 1, 0, 4, StationBlocks.MEMORY_VAULT.get(), back),
            new PartSpec( 2, 0, 4, StationBlocks.POWER.get(), back),
            new PartSpec(-2, 1, 4, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec( 2, 1, 4, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec(-2, 2, 4, StationBlocks.COOLANT.get(), back),
            new PartSpec(-1, 2, 4, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec( 1, 2, 4, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec( 2, 2, 4, StationBlocks.COOLANT.get(), back),

            // Forked Elevated Cryo-Exhaust Tail Fins (depth = 5, open ground tunnel at up=0)
            new PartSpec(-2, 1, 5, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec(-1, 1, 5, StationBlocks.COMPUTE.get(), back),
            new PartSpec( 0, 1, 5, StationBlocks.EXCHANGE.get(), back),
            new PartSpec( 1, 1, 5, StationBlocks.COMPUTE.get(), back),
            new PartSpec( 2, 1, 5, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec(-2, 2, 5, StationBlocks.COLUMN.get(), back),
            new PartSpec( 0, 2, 5, StationBlocks.CORE.get(), back),
            new PartSpec( 2, 2, 5, StationBlocks.COLUMN.get(), back),

            // Upper Wing Spires & 4th-Story Quantum Chamber
            new PartSpec(-3, 3, 3, StationBlocks.CRYO_CONDENSER.get(), otherSide),
            new PartSpec(-2, 3, 3, StationBlocks.NEURAL_BUS.get(), otherSide),
            new PartSpec( 2, 3, 3, StationBlocks.NEURAL_BUS.get(), portSide),
            new PartSpec( 3, 3, 3, StationBlocks.CRYO_CONDENSER.get(), portSide),
            new PartSpec(-1, 3, 2, StationBlocks.GLASS.get(), front),
            new PartSpec( 1, 3, 2, StationBlocks.GLASS.get(), front),
            new PartSpec(-1, 3, 3, StationBlocks.COMPUTE.get(), front),
            new PartSpec( 1, 3, 3, StationBlocks.COMPUTE.get(), front),
            new PartSpec(-1, 3, 4, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec( 0, 3, 4, StationBlocks.CORE.get(), back),
            new PartSpec( 1, 3, 4, StationBlocks.CRYO_CONDENSER.get(), back),

            // 5th & 6th-Story Suspended Singularity Halo Bridge & Apex Crown
            new PartSpec(-2, 4, 3, StationBlocks.COLUMN.get(), otherSide),
            new PartSpec(-1, 4, 3, StationBlocks.NEURAL_BUS.get(), front),
            new PartSpec( 0, 4, 3, StationBlocks.CORE.get(), front),
            new PartSpec( 1, 4, 3, StationBlocks.NEURAL_BUS.get(), front),
            new PartSpec( 2, 4, 3, StationBlocks.COLUMN.get(), portSide),
            new PartSpec( 0, 4, 4, StationBlocks.CRYO_CONDENSER.get(), back),
            new PartSpec( 0, 5, 3, StationBlocks.CORE.get(), front)
        );
    }

    /** Standalone 5x4x4 Non-Rectangular Sky-Gantry AI Execution Unit (47 blocks): Twin Mecha Claws, 4 Drone Bays, Android Stasis Pod & Radar Towers. */
    public static List<PartSpec> executorBlueprint(Direction front) {
        Direction portSide = front.getCounterClockWise();
        Direction otherSide = front.getClockWise();
        Direction back = front.getOpposite();
        return List.of(
            // Layer y=0 (18 blocks): Wide Forward Servo Pincers, Logistics Pods & 4-Bay Forked Hangar Deck
            new PartSpec(-2, 0, 0, StationBlocks.SERVO_ACTUATOR.get(), front),
            new PartSpec(-1, 0, 0, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 0, 0, 0, StationBlocks.EXECUTION_UNIT.get(), front),
            new PartSpec( 1, 0, 0, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 2, 0, 0, StationBlocks.SERVO_ACTUATOR.get(), front),
            new PartSpec(-2, 0, 1, StationBlocks.EXCHANGE.get(), otherSide),
            new PartSpec(-1, 0, 1, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 0, 0, 1, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 1, 0, 1, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 2, 0, 1, StationBlocks.POWER.get(), portSide),
            new PartSpec(-2, 0, 2, StationBlocks.DRONE_BAY.get(), otherSide),
            new PartSpec(-1, 0, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 0, 0, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 1, 0, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 2, 0, 2, StationBlocks.DRONE_BAY.get(), portSide),
            new PartSpec(-1, 0, 3, StationBlocks.DRONE_BAY.get(), back),
            new PartSpec( 0, 0, 3, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 1, 0, 3, StationBlocks.DRONE_BAY.get(), back),

            // Layer y=1 (15 blocks): Upper Servo Arms, Panoramic Android Avatar Bay & Forked Rear Pylons
            new PartSpec(-1, 1, 0, StationBlocks.SERVO_ACTUATOR.get(), front),
            new PartSpec( 0, 1, 0, StationBlocks.ACTUATOR_GLASS.get(), front),
            new PartSpec( 1, 1, 0, StationBlocks.SERVO_ACTUATOR.get(), front),
            new PartSpec(-2, 1, 1, StationBlocks.ACTUATOR_CASING.get(), otherSide),
            new PartSpec(-1, 1, 1, StationBlocks.ACTUATOR_GLASS.get(), otherSide),
            new PartSpec( 0, 1, 1, StationBlocks.ANDROID_BAY.get(), front),
            new PartSpec( 1, 1, 1, StationBlocks.ACTUATOR_GLASS.get(), portSide),
            new PartSpec( 2, 1, 1, StationBlocks.ACTUATOR_CASING.get(), portSide),
            new PartSpec(-2, 1, 2, StationBlocks.ACTUATOR_GLASS.get(), otherSide),
            new PartSpec(-1, 1, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 0, 1, 2, StationBlocks.ROBOT.get(), back),
            new PartSpec( 1, 1, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 2, 1, 2, StationBlocks.ACTUATOR_GLASS.get(), portSide),
            new PartSpec(-1, 1, 3, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 1, 1, 3, StationBlocks.ACTUATOR_CASING.get(), back),

            // Layer y=2 (10 blocks): Forward Twin Optical Pods, Flight Control Bridge & Open Hangar Launch Wells
            new PartSpec(-1, 2, 0, StationBlocks.VISION_SENSOR.get(), front),
            new PartSpec( 1, 2, 0, StationBlocks.VISION_SENSOR.get(), front),
            new PartSpec(-2, 2, 1, StationBlocks.ACTUATOR_CASING.get(), otherSide),
            new PartSpec(-1, 2, 1, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 0, 2, 1, StationBlocks.DRONE_CONTROLLER.get(), front),
            new PartSpec( 1, 2, 1, StationBlocks.ACTUATOR_CASING.get(), front),
            new PartSpec( 2, 2, 1, StationBlocks.ACTUATOR_CASING.get(), portSide),
            new PartSpec(-1, 2, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 0, 2, 2, StationBlocks.ACTUATOR_GLASS.get(), back),
            new PartSpec( 1, 2, 2, StationBlocks.ACTUATOR_CASING.get(), back),

            // Layer y=3 (4 blocks): Wide-Stance Twin Radar Gantry Towers & Wireless Cradle
            new PartSpec(-2, 3, 1, StationBlocks.VISION_SENSOR.get(), front),
            new PartSpec( 2, 3, 1, StationBlocks.VISION_SENSOR.get(), front),
            new PartSpec(-1, 3, 2, StationBlocks.ACTUATOR_CASING.get(), back),
            new PartSpec( 1, 3, 2, StationBlocks.ACTUATOR_CASING.get(), back)
        );
    }

    public static void placeExecutionUnit(LevelWriter level, BlockPos execPos, Direction front, boolean withWireless) {
        StationBlocks.UPDATING_FORMED.set(true);
        try {
            for (PartSpec spec : executorBlueprint(front)) {
                BlockPos pos = offset(execPos, front, spec.side(), spec.up(), spec.depth());
                BlockState state = spec.block().defaultBlockState();
                if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                    state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, spec.outward());
                }
                level.setBlock(pos, state, 3);
            }
            if (withWireless) {
                level.setBlock(executorWirelessPos(execPos, front), StationBlocks.WIRELESS.get().defaultBlockState(), 3);
            }
        } finally {
            StationBlocks.UPDATING_FORMED.set(false);
        }
        if (level instanceof ServerLevel sl && sl.getBlockEntity(execPos) instanceof StationEntity se) {
            se.refreshMultiblockFormation(sl);
            StationGrid.get(sl).updateExecutor(sl, se);
        }
    }

    public static List<PartSpec> blueprintForGrade(Direction front, int targetGrade) {
        List<PartSpec> all = new ArrayList<>(blueprint(front));
        if (targetGrade >= 2) all.addAll(tier2Additions(front));
        if (targetGrade >= 3) all.addAll(tier3Additions(front));
        return List.copyOf(all);
    }

    public static void placeStructure(LevelWriter level, BlockPos terminalPos, Direction front, boolean withWireless) {
        placeStructure(level, terminalPos, front, 1, withWireless);
    }

    public static void placeStructure(LevelWriter level, BlockPos terminalPos, Direction front, int targetGrade, boolean withWireless) {
        StationBlocks.UPDATING_FORMED.set(true);
        try {
            for (PartSpec spec : blueprintForGrade(front, Math.clamp(targetGrade, 1, 3))) {
                BlockPos pos = offset(terminalPos, front, spec.side(), spec.up(), spec.depth());
                BlockState state = spec.block().defaultBlockState();
                if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                    state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, spec.outward());
                }
                level.setBlock(pos, state, 3);
            }
            if (withWireless) {
                level.setBlock(wirelessPos(terminalPos, front), StationBlocks.WIRELESS.get().defaultBlockState(), 3);
            }
        } finally {
            StationBlocks.UPDATING_FORMED.set(false);
        }
        if (level instanceof ServerLevel sl && sl.getBlockEntity(terminalPos) instanceof StationEntity se) {
            se.refreshMultiblockFormation(sl);
            StationGrid.get(sl).update(sl, se);
        }
    }

    public int fluid(boolean hot) { return hot ? hotWater : water; }
    public int fluidCapacity() { return getBlockState().is(StationBlocks.COOLANT.get()) ? 8 * BUCKET : BUCKET; }
    public int fluidRoom() {
        return fluidCapacity() - water - (getBlockState().is(StationBlocks.COOLANT.get()) ? 0 : hotWater);
    }
    public boolean accepts(boolean hot) {
        if (getBlockState().is(StationBlocks.COOLANT.get())) return !hot;
        return hot ? water == 0 : hotWater == 0;
    }
    public boolean canDrain(boolean hot) {
        return !getBlockState().is(StationBlocks.COOLANT.get()) || hot;
    }
    public boolean fluidFace(Direction side, boolean input) {
        if (getBlockState().is(StationBlocks.COOLANT.get())) return true;
        if (!(getBlockState().getBlock() instanceof WaterTransport)) return false;
        if (side == null) return true;
        var output = getBlockState().getValue(BlockStateProperties.FACING);
        return input ? side != output : side == output;
    }
    public void restoreFluid(int cold, int hot) { water = cold; hotWater = hot; }
    public void changeFluid(boolean hot, int delta) {
        long updated = (long) fluid(hot) + delta;
        boolean coolant = getBlockState().is(StationBlocks.COOLANT.get());
        if (updated < 0 || updated > fluidCapacity() || (!coolant && updated > 0 && fluid(!hot) > 0))
            throw new IllegalArgumentException("invalid fluid transfer");
        if (hot) hotWater = (int) updated; else water = (int) updated;
        setChanged();
    }

    @Override protected Component getDefaultName() {
        if (getBlockState().is(StationBlocks.EXECUTION_UNIT.get())) {
            return Component.translatable("block.aibotassist.execution_unit");
        }
        if (getBlockState().is(StationBlocks.DRONE_BAY.get())) {
            return Component.translatable("block.aibotassist.drone_bay");
        }
        if (getBlockState().is(StationBlocks.EXCHANGE.get())) {
            return Component.translatable("block.aibotassist.item_exchange");
        }
        return Component.translatable("block.aibotassist.operation_terminal");
    }
    @Override protected NonNullList<ItemStack> getItems() { return items; }
    @Override protected void setItems(NonNullList<ItemStack> stacks) { items = stacks; }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        if (getBlockState().is(StationBlocks.TERMINAL.get())) {
            return slot == SUBAGENT_SLOT && stack.is(StationChip.ORCHESTRATION.item());
        }
        if (getBlockState().is(StationBlocks.EXECUTION_UNIT.get())) {
            return stack.is(StationBlocks.CRAFTING_MODULE.get()) || isEngineeringTool(stack);
        }
        return super.canPlaceItem(slot, stack);
    }
    @Override public int getContainerSize() {
        if (getBlockState().is(StationBlocks.TERMINAL.get())
            || getBlockState().is(StationBlocks.EXECUTION_UNIT.get())
            || getBlockState().is(StationBlocks.EXCHANGE.get())) return 27;
        if (getBlockState().is(StationBlocks.DRONE_BAY.get())) return 9;
        if (getBlockState().is(StationBlocks.ITEM_PIPE.get()) || getBlockState().is(StationBlocks.GENERATOR.get())) return 1;
        return 0;
    }
    @Override protected AbstractContainerMenu createMenu(int id, Inventory inventory) {
        if (getBlockState().is(StationBlocks.DRONE_BAY.get())) {
            return new DispenserMenu(id, inventory, this);
        }
        if (getBlockState().is(StationBlocks.GENERATOR.get())) {
            return null; // Operated through the generator control screen.
        }
        if (isExecutionController() || getBlockState().is(StationBlocks.TERMINAL.get())) {
            return new ChestMenu(MenuType.GENERIC_9x3, id, inventory, this, 3) {
                @Override protected net.minecraft.world.inventory.Slot addSlot(net.minecraft.world.inventory.Slot slot) {
                    if (slot.container != StationEntity.this) return super.addSlot(slot);
                    return super.addSlot(new net.minecraft.world.inventory.Slot(slot.container, slot.getContainerSlot(), slot.x, slot.y) {
                        @Override public boolean mayPlace(ItemStack stack) {
                            return container.canPlaceItem(getContainerSlot(), stack);
                        }
                    });
                }
            };
        }
        return new ChestMenu(MenuType.GENERIC_9x3, id, inventory, this, 3);
    }

    public int stored() { return stored; }
    public void setTransferredAmount(int amount) { stored = Math.clamp(amount, 0, capacity()); }
    public int capacity() {
        return getBlockState().is(StationBlocks.POWER.get()) || getBlockState().is(StationBlocks.GENERATOR.get()) ? 64000 : 8000;
    }
    public int room() { return capacity() - stored; }
    public void insert(int amount) {
        if (amount < 0 || amount > room()) throw new IllegalArgumentException("invalid port input");
        stored += amount;
        setChanged();
    }

    private long currentIoSec() {
        return level != null ? level.getGameTime() / 20L : 0L;
    }

    public int availablePortQuota(int perSecLimit, boolean input) {
        long sec = currentIoSec();
        int used = (sec == ioWindowSec) ? (input ? ioInUsed : ioOutUsed) : 0;
        return Math.max(0, perSecLimit - used);
    }

    private void recordPortIo(int amount, boolean input) {
        if (amount <= 0) return;
        long sec = currentIoSec();
        if (sec != ioWindowSec) {
            ioWindowSec = sec;
            ioInUsed = 0;
            ioOutUsed = 0;
        }
        if (input) ioInUsed += amount;
        else ioOutUsed += amount;
    }

    /** External cable/pipe energy receive with per-port rate limit (1600 FE/s on POWER ports). */
    public int receiveExternalEnergy(int maxAmount, boolean simulate) {
        if (maxAmount < 0) throw new IllegalArgumentException("negative transfer");
        if (maxAmount == 0) return 0;
        boolean rackPort = getBlockState().is(StationBlocks.POWER.get());
        int rateCap = rackPort ? availablePortQuota(WorkstationRules.POWER_PORT_MAX_FE_PER_SEC, true) : maxAmount;
        int accepted = Math.min(room(), Math.min(maxAmount, rateCap));
        if (!simulate && accepted > 0) {
            stored += accepted;
            if (rackPort) recordPortIo(accepted, true);
            setChanged();
        }
        return accepted;
    }

    /** External fluid pipe/pump I/O with per-port rate limit (250 mB/op, 1000 mB/s on COOLANT ports). */
    public int transferExternalFluid(boolean hot, int maxDroplets, boolean input, boolean simulate) {
        if (maxDroplets < 0) throw new IllegalArgumentException("negative transfer");
        if (maxDroplets == 0 || (input ? !accepts(hot) : !canDrain(hot))) return 0;
        boolean rackPort = getBlockState().is(StationBlocks.COOLANT.get());
        int limit = maxDroplets;
        if (rackPort) {
            int opMax = WorkstationRules.COOLANT_PORT_MAX_MB_PER_OP * 81;
            int secRem = availablePortQuota(WorkstationRules.COOLANT_PORT_MAX_MB_PER_SEC * 81, input);
            limit = Math.min(limit, Math.min(opMax, secRem));
        }
        int amount = Math.min(limit, input ? fluidRoom() : fluid(hot));
        if (!simulate && amount > 0) {
            if (rackPort) recordPortIo(amount, input);
            changeFluid(hot, input ? amount : -amount);
        }
        return amount;
    }

    /** External item pipe/hopper transfer quota on EXCHANGE ports (16 items/op, 64 items/s). */
    public int claimExchangeQuota(int requested, boolean input, boolean simulate) {
        if (requested <= 0) return 0;
        if (!getBlockState().is(StationBlocks.EXCHANGE.get())) return requested;
        int opMax = WorkstationRules.EXCHANGE_PORT_MAX_ITEMS_PER_OP;
        int secRem = availablePortQuota(WorkstationRules.EXCHANGE_PORT_MAX_ITEMS_PER_SEC, input);
        int allowed = Math.min(requested, Math.min(opMax, secRem));
        if (!simulate && allowed > 0) {
            recordPortIo(allowed, input);
            setChanged();
        }
        return allowed;
    }

    public long[] createTransferSnapshot() {
        return new long[]{stored, water, hotWater, ioWindowSec, ioInUsed, ioOutUsed};
    }

    public void restoreTransferSnapshot(long[] snap) {
        this.stored = (int) snap[0];
        this.water = (int) snap[1];
        this.hotWater = (int) snap[2];
        this.ioWindowSec = snap[3];
        this.ioInUsed = (int) snap[4];
        this.ioOutUsed = (int) snap[5];
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (devicePaused) tag.putBoolean("DevicePaused",true);
        ContainerHelper.saveAllItems(tag, items, registries);
        tag.putInt("Buffer", stored);
        tag.putInt("Water", water);
        tag.putInt("HotWater", hotWater);
        tag.putLong("PoweredUntil", poweredUntil);
        tag.putInt("BilledUnits", billedUnits);
        tag.putInt("BurnTicks", burnTicks);
        tag.putLongArray("RedstoneNodes", redstoneNodes.stream().mapToLong(BlockPos::asLong).toArray());
        if (dataUuid != null) tag.putUUID("DataId", dataUuid);
        tag.putInt("PaidGrade", paidGrade);
        tag.putLong("Election", election);
        if (!incomingPackages.isEmpty()) {
            CompoundTag incoming=new CompoundTag();
            incomingPackages.forEach(incoming::putInt);
            tag.put("IncomingPackages",incoming);
        }
        if (linkedServer != null) tag.putLong("LinkedServer", linkedServer.asLong());
        tag.putInt("VisualGrade", visualGrade);
        tag.putBoolean("VisualOnline", visualOnline);
        tag.putBoolean("VisualWorking", visualWorking);
        tag.putInt("VisualLoadPct", visualLoadPct);
        tag.putBoolean("VisualWireless", visualWireless);
        tag.putLong("WorkingUntil", workingUntil);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("VisualSyncOnly", true);
        tag.putString("ScreenModel", screenModel);
        tag.putInt("VisualGrade", visualGrade);
        tag.putBoolean("VisualOnline", visualOnline);
        tag.putBoolean("VisualWorking", visualWorking);
        tag.putInt("VisualLoadPct", visualLoadPct);
        tag.putBoolean("VisualWireless", visualWireless);
        return tag;
    }

    @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.getBoolean("VisualSyncOnly")) {
            screenModel = tag.getString("ScreenModel");
            int prevGrade = visualGrade;
            visualGrade = tag.getInt("VisualGrade");
            visualOnline = tag.getBoolean("VisualOnline");
            visualWorking = tag.getBoolean("VisualWorking");
            visualLoadPct = tag.getInt("VisualLoadPct");
            visualWireless = tag.getBoolean("VisualWireless");
            if (level != null && level.isClientSide && prevGrade != visualGrade) {
                BlockState s = getBlockState();
                level.sendBlockUpdated(worldPosition, s, s, 8);
            }
            return;
        }
        devicePaused=tag.getBoolean("DevicePaused");
        items = NonNullList.withSize(27, ItemStack.EMPTY);
        var savedItems = tag.getList("Items",net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i=savedItems.size()-1;i>=0;i--) {
            var row=savedItems.getCompound(i);
            String oldId=row.getString("id");
            String mapped=StationChip.savedItemId(oldId);
            if (mapped == null) savedItems.remove(i);
            else if (!mapped.equals(oldId)) row.putString("id",mapped);
        }
        ContainerHelper.loadAllItems(tag, items, registries);
        if (getBlockState().is(StationBlocks.TERMINAL.get()) && !items.get(SUBAGENT_SLOT).is(StationChip.ORCHESTRATION.item())) {
            // Move existing hardware into its new socket without discarding the displaced stack.
            for (int slot = 0; slot < items.size(); slot++) {
                if (items.get(slot).is(StationChip.ORCHESTRATION.item())) {
                    java.util.Collections.swap(items, SUBAGENT_SLOT, slot);
                    break;
                }
            }
        }
        boolean port = getBlockState().is(StationBlocks.COOLANT.get());
        boolean energyBlock = getBlockState().is(StationBlocks.POWER.get())
            || getBlockState().is(StationBlocks.ENERGY_PIPE.get())
            || getBlockState().is(StationBlocks.GENERATOR.get());
        stored = energyBlock ? Math.clamp(tag.getInt("Buffer"), 0, capacity()) : 0;
        water = !tag.contains("Water") && port ? 81 * Math.clamp(tag.getInt("Buffer"), 0, 8000)
            : Math.clamp(tag.getInt("Water"), 0, fluidCapacity());
        hotWater = Math.clamp(tag.getInt("HotWater"), 0, port || water == 0 ? fluidCapacity() : 0);
        poweredUntil = tag.getLong("PoweredUntil");
        billedUnits = tag.getInt("BilledUnits");
        burnTicks = tag.getInt("BurnTicks");
        redstoneNodes.clear();
        for (long pos : tag.getLongArray("RedstoneNodes")) redstoneNodes.add(BlockPos.of(pos));
        dataUuid = tag.hasUUID("DataId") ? tag.getUUID("DataId") : null;
        paidGrade = Math.max(1, tag.getInt("PaidGrade"));
        election = tag.getLong("Election");
        incomingPackages.clear();
        var incoming=tag.getCompound("IncomingPackages");
        for (String key:incoming.getAllKeys()) if (incoming.getInt(key)>0) incomingPackages.put(key,incoming.getInt(key));
        linkedServer = tag.contains("LinkedServer", net.minecraft.nbt.Tag.TAG_LONG)
            ? BlockPos.of(tag.getLong("LinkedServer")) : null;
        visualGrade = tag.getInt("VisualGrade");
        visualOnline = tag.getBoolean("VisualOnline");
        visualWorking = tag.getBoolean("VisualWorking");
        visualLoadPct = tag.getInt("VisualLoadPct");
        visualWireless = tag.getBoolean("VisualWireless");
        workingUntil = tag.getLong("WorkingUntil");
    }

    private final java.util.Map<String,Integer> incomingPackages=new java.util.HashMap<>();
    public String deliveryAddress() {
        return "AIBot-" + level.dimension().location() + "-" + worldPosition.getX() + "-" + worldPosition.getY() + "-" + worldPosition.getZ();
    }
    public int incoming(Item item) {
        return incomingPackages.getOrDefault(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString(),0);
    }
    public void recordIncoming(Item item,int delta) {
        String id=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
        int total=incomingPackages.getOrDefault(id,0)+delta;
        if (total>0) incomingPackages.put(id,total); else incomingPackages.remove(id);
        setChanged();
    }
    public void clearIncoming() { incomingPackages.clear(); setChanged(); }
    /** Create hands over whole parcels. Refuse the entire parcel when any stack would overflow. */
    public boolean unpackDelivery(List<ItemStack> contents, boolean simulate) {
        if (!getBlockState().is(StationBlocks.EXCHANGE.get())) return false;
        var buffer = new net.minecraft.world.SimpleContainer(getContainerSize());
        for (int i = 0; i < buffer.getContainerSize(); i++) buffer.setItem(i, getItem(i).copy());
        for (var stack : contents) {
            var rest = stack.copy();
            Salvage.insert(buffer, buffer.getContainerSize(), rest);
            if (!rest.isEmpty()) return false;
        }
        if (!simulate) {
            for (int i = 0; i < buffer.getContainerSize(); i++) setItem(i, buffer.getItem(i));
            for (var stack : contents)
                if (stack.getComponentsPatch().isEmpty() && incoming(stack.getItem()) > 0)
                    recordIncoming(stack.getItem(), -Math.min(stack.getCount(), incoming(stack.getItem())));
            setChanged();
        }
        return true;
    }
    public BlockPos linkedServer() { return linkedServer; }
    public void setLinkedServer(BlockPos pos) { linkedServer = pos; setChanged(); }

    public boolean hasCraftingModule() {
        for (int slot = 0; slot < items.size(); slot++) {
            if (items.get(slot).is(StationBlocks.CRAFTING_MODULE.get())) return true;
        }
        return false;
    }

    public boolean installCraftingModule(ItemStack singleModule) {
        if (hasCraftingModule()) return false;
        for (int slot = 0; slot < items.size(); slot++) {
            if (items.get(slot).isEmpty()) {
                items.set(slot, singleModule.copyWithCount(1));
                setChanged();
                return true;
            }
        }
        return false;
    }

    public ItemStack extractCraftingModule() {
        for (int slot = 0; slot < items.size(); slot++) {
            if (items.get(slot).is(StationBlocks.CRAFTING_MODULE.get())) {
                ItemStack removed = removeItemNoUpdate(slot);
                setChanged();
                return removed;
            }
        }
        return ItemStack.EMPTY;
    }

    void assignDataId(ServerLevel server, java.util.UUID requested) {
        dataUuid = StationDataIds.get(server).claim(server, worldPosition, requested);
        setChanged();
    }

    void releaseDataId(ServerLevel server) {
        if (dataUuid != null) StationDataIds.get(server).release(server, worldPosition, dataUuid);
    }

    public java.util.UUID dataId() {
        if (dataUuid == null && level instanceof ServerLevel server) {
            dataUuid = StationDataIds.get(server).claim(server, worldPosition, null);
            setChanged();
        }
        return dataUuid != null ? dataUuid : java.util.UUID.randomUUID();
    }

    List<StationEntity> exchanges() {
        if (isExecutionController()) return executorPortsOfType(StationBlocks.EXCHANGE.get());
        List<StationEntity> all = new ArrayList<>();
        for (var exec : linkedExecutors()) {
            for (var ex : exec.executorPortsOfType(StationBlocks.EXCHANGE.get())) {
                if (!all.contains(ex)) all.add(ex);
            }
        }
        for (var ex : portsOfType(Math.max(1, grade()), StationBlocks.EXCHANGE.get())) {
            if (!all.contains(ex)) all.add(ex);
        }
        return List.copyOf(all);
    }

    StationEntity exchange() {
        var all = exchanges();
        for (var ex : all) {
            for (int i = 0; i < ex.getContainerSize(); i++) {
                if (ex.getItem(i).isEmpty()) return ex;
            }
        }
        return all.isEmpty() ? null : all.getFirst();
    }

    public StationEntity dataModule() {
        if (level == null) return null;
        BlockPos dmPos = cell(-1, 2, 1);
        return level.hasChunkAt(dmPos) && level.getBlockState(dmPos).is(StationBlocks.DATA_MODULE.get())
            && level.getBlockEntity(dmPos) instanceof StationEntity dm ? dm : null;
    }

    private boolean devicePaused;
    boolean devicePaused() { return devicePaused; }
    void setDevicePaused(boolean paused) { devicePaused=paused; setChanged(); }
    int burnTicks() { return burnTicks; }

    void tickGenerator(ServerLevel server) {
        if (devicePaused) return;
        if (burnTicks <= 0 && room() >= 40) {
            ItemStack fuel = items.get(0);
            if (UtilityDevice.isFuel(fuel)) {
                burnTicks = fuel.is(Items.COAL_BLOCK) ? 1600 : 160;
                fuel.shrink(1);
                setChanged();
            }
        }
        if (burnTicks > 0) {
            burnTicks--;
            int gen = Math.min(40, room());
            if (gen > 0) {
                stored += gen;
                setChanged();
            }
        }
        if (stored > 0) {
            UtilityPipe.pushEnergy(server, this);
        }
    }

    public boolean module(BlockPos pos, Block expected) {
        return level != null && level.hasChunkAt(pos) && level.getBlockState(pos).is(expected);
    }

    public boolean isExecutionController() {
        return getBlockState().is(StationBlocks.EXECUTION_UNIT.get());
    }

    public boolean wireless() {
        Direction front = frontOf(getBlockState());
        if (isExecutionController()) {
            return module(executorWirelessPos(worldPosition, front), StationBlocks.WIRELESS.get())
                || module(offset(worldPosition, front, 0, 3, 0), StationBlocks.WIRELESS.get())
                || module(worldPosition.above(3), StationBlocks.WIRELESS.get());
        }
        return module(wirelessPos(worldPosition, front), StationBlocks.WIRELESS.get())
            || module(worldPosition.above(3), StationBlocks.WIRELESS.get());
    }

    public static boolean isPortBlock(Block b) {
        return b == StationBlocks.POWER.get()
            || b == StationBlocks.COOLANT.get()
            || b == StationBlocks.EXCHANGE.get()
            || b == StationBlocks.INTERFACE.get();
    }

    public static boolean isShellBlock(Block b) {
        return b == StationBlocks.CASING.get()
            || b == StationBlocks.GLASS.get()
            || b == StationBlocks.COLUMN.get();
    }

    public static boolean isExecutorPortBlock(Block b) {
        return b == StationBlocks.POWER.get()
            || b == StationBlocks.EXCHANGE.get()
            || b == StationBlocks.INTERFACE.get();
    }

    public static boolean isExecutorShellBlock(Block b) {
        return b == StationBlocks.ACTUATOR_CASING.get()
            || b == StationBlocks.ACTUATOR_GLASS.get();
    }

    public static boolean isExecutorFlexibleShellSlot(Block blueprintPart) {
        return isExecutorShellBlock(blueprintPart) || isExecutorPortBlock(blueprintPart);
    }

    /** True for any outer-casing, viewport, cooling-column, or I/O port slot in the multiblock blueprint. */
    public static boolean isFlexibleShellSlot(Block blueprintPart) {
        return isShellBlock(blueprintPart) || isPortBlock(blueprintPart);
    }

    private BlockPos cell(int side, int up, int depth) {
        return offset(worldPosition, frontOf(getBlockState()), side, up, depth);
    }

    private boolean matchesParts(List<PartSpec> parts) {
        if (level == null) return false;
        for (var part : parts) {
            var pos = cell(part.side(), part.up(), part.depth());
            if (!level.hasChunkAt(pos)) return false;
            Block actual = level.getBlockState(pos).getBlock();
            if (isFlexibleShellSlot(part.block())) {
                if (!isFlexibleShellSlot(actual)) return false;
            } else if (actual != part.block()) {
                return false;
            }
        }
        return true;
    }

    public int structuralTier() {
        Direction front = frontOf(getBlockState());
        if (!matchesParts(blueprint(front))) return 0;
        if (!matchesParts(tier2Additions(front))) return 1;
        if (!matchesParts(tier3Additions(front))) return 2;
        return 3;
    }

    public PortCounts countPorts(int candidateGrade) {
        if (level == null || candidateGrade <= 0) return new PortCounts(0, 0, 0, 0);
        int p = 0, c = 0, e = 0, d = 0;
        Direction front = frontOf(getBlockState());
        for (var part : blueprintForGrade(front, Math.clamp(candidateGrade, 1, 3))) {
            if (!isFlexibleShellSlot(part.block())) continue;
            BlockPos pos = cell(part.side(), part.up(), part.depth());
            if (!level.hasChunkAt(pos)) continue;
            Block actual = level.getBlockState(pos).getBlock();
            if (actual == StationBlocks.POWER.get()) p++;
            else if (actual == StationBlocks.COOLANT.get()) c++;
            else if (actual == StationBlocks.EXCHANGE.get()) e++;
            else if (actual == StationBlocks.INTERFACE.get()) d++;
        }
        return new PortCounts(p, c, e, d);
    }

    public int grade() {
        int st = structuralTier();
        for (int g = st; g >= 1; g--) {
            if (countPorts(g).meets(WorkstationRules.portRule(g))) return g;
        }
        return 0;
    }

    public List<StationEntity> portsOfType(int grade, Block portBlock) {
        if (level == null || grade <= 0) return List.of();
        List<StationEntity> list = new ArrayList<>();
        Direction front = frontOf(getBlockState());
        for (var part : blueprintForGrade(front, Math.clamp(grade, 1, 3))) {
            if (!isFlexibleShellSlot(part.block())) continue;
            BlockPos pos = cell(part.side(), part.up(), part.depth());
            if (level.hasChunkAt(pos) && level.getBlockState(pos).is(portBlock)
                    && level.getBlockEntity(pos) instanceof StationEntity se) {
                list.add(se);
            }
        }
        return list;
    }

    List<BlockPos> interfaces(int grade) {
        var result = new ArrayList<BlockPos>();
        Direction front = frontOf(getBlockState());
        for (var part : blueprintForGrade(front, Math.clamp(grade, 1, 3))) {
            if (!isFlexibleShellSlot(part.block())) continue;
            var pos = cell(part.side(), part.up(), part.depth());
            if (module(pos, StationBlocks.INTERFACE.get())) result.add(pos);
        }
        return result;
    }

    public boolean executorStructuralFormed() {
        if (level == null || !isExecutionController()) return false;
        Direction front = frontOf(getBlockState());
        for (var part : executorBlueprint(front)) {
            var pos = cell(part.side(), part.up(), part.depth());
            if (!level.hasChunkAt(pos)) return false;
            Block actual = level.getBlockState(pos).getBlock();
            if (isExecutorFlexibleShellSlot(part.block())) {
                if (!isExecutorFlexibleShellSlot(actual)) return false;
            } else if (actual != part.block()) {
                return false;
            }
        }
        return true;
    }

    public PortCounts executorCountPorts() {
        if (level == null || !isExecutionController()) return new PortCounts(0, 0, 0, 0);
        int p = 0, e = 0, d = 0;
        Direction front = frontOf(getBlockState());
        for (var part : executorBlueprint(front)) {
            if (!isExecutorFlexibleShellSlot(part.block())) continue;
            BlockPos pos = cell(part.side(), part.up(), part.depth());
            if (!level.hasChunkAt(pos)) continue;
            Block actual = level.getBlockState(pos).getBlock();
            if (actual == StationBlocks.POWER.get()) p++;
            else if (actual == StationBlocks.EXCHANGE.get()) e++;
            else if (actual == StationBlocks.INTERFACE.get()) d++;
        }
        return new PortCounts(p, 0, e, d);
    }

    public int executorGrade() {
        if (!executorStructuralFormed()) return 0;
        return executorCountPorts().meets(WorkstationRules.EXEC_PORT_RULE) ? 1 : 0;
    }

    public List<StationEntity> executorPortsOfType(Block portBlock) {
        if (level == null || !isExecutionController()) return List.of();
        List<StationEntity> list = new ArrayList<>();
        Direction front = frontOf(getBlockState());
        for (var part : executorBlueprint(front)) {
            if (!isExecutorFlexibleShellSlot(part.block())) continue;
            BlockPos pos = cell(part.side(), part.up(), part.depth());
            if (level.hasChunkAt(pos) && level.getBlockState(pos).is(portBlock)
                    && level.getBlockEntity(pos) instanceof StationEntity se) {
                list.add(se);
            }
        }
        return list;
    }

    List<BlockPos> executorInterfaces() {
        if (level == null || !isExecutionController()) return List.of();
        var result = new ArrayList<BlockPos>();
        Direction front = frontOf(getBlockState());
        for (var part : executorBlueprint(front)) {
            if (!isExecutorFlexibleShellSlot(part.block())) continue;
            var pos = cell(part.side(), part.up(), part.depth());
            if (module(pos, StationBlocks.INTERFACE.get())) result.add(pos);
        }
        return result;
    }

    public List<StationEntity> executorDroneBays() {
        if (level == null || !isExecutionController() || !executorStructuralFormed()) return List.of();
        List<StationEntity> bays = new ArrayList<>();
        Direction front = frontOf(getBlockState());
        for (var part : executorBlueprint(front)) {
            if (part.block() == StationBlocks.DRONE_BAY.get()) {
                BlockPos p = cell(part.side(), part.up(), part.depth());
                if (level.hasChunkAt(p) && level.getBlockState(p).is(StationBlocks.DRONE_BAY.get())
                        && level.getBlockEntity(p) instanceof StationEntity bay) {
                    bays.add(bay);
                }
            }
        }
        return bays;
    }

    public int executorDroneCount() {
        int total = 0;
        for (StationEntity bay : executorDroneBays()) {
            for (int i = 0; i < bay.getContainerSize(); i++) {
                ItemStack s = bay.getItem(i);
                if (s.is(StationBlocks.DRONE.get())) total += s.getCount();
            }
        }
        return total;
    }

    public int executorDroneCapacity() {
        return executorDroneBays().size() * 9 * 16;
    }

    public BlockPos executorDroneLaunchPos() {
        return cell(0, 2, 1).above();
    }

    public BlockPos androidSpawnPos() {
        Direction front = frontOf(getBlockState());
        BlockPos pad = worldPosition.relative(front);
        if (level != null && level.getBlockState(pad).isAir() && level.getBlockState(pad.above()).isAir()) {
            return pad;
        }
        return executorDroneLaunchPos();
    }

    public String executorSupply(boolean consume) {
        if (executorGrade() == 0) {
            if (executorStructuralFormed()) {
                var counts = executorCountPorts();
                var rule = WorkstationRules.EXEC_PORT_RULE;
                if (counts.total() > rule.maxTotalPorts()) {
                    return "AI 执行单元外壳端口过多（上限 " + rule.maxTotalPorts() + " 个）";
                }
                return "AI 执行单元端口不足：至少需 电源×" + rule.minPower() + "、物品交换×" + rule.minExchange()
                    + "（当前 电×" + counts.power() + " 物×" + counts.exchange() + "，可放置在任意执行单元外壳位置）";
            }
            Direction front = frontOf(getBlockState());
            for (PartSpec part : executorBlueprint(front)) {
                BlockPos pos = cell(part.side(), part.up(), part.depth());
                Block actual = (level != null && level.hasChunkAt(pos)) ? level.getBlockState(pos).getBlock() : null;
                boolean ok = actual != null && (isExecutorFlexibleShellSlot(part.block())
                    ? isExecutorFlexibleShellSlot(actual) : actual == part.block());
                if (!ok) {
                    return "AI 执行单元结构不完整：缺少 " + part.block().getName().getString() + "（" + pos.toShortString() + "）";
                }
            }
            return "AI 执行单元结构不完整";
        }
        long now = level instanceof ServerLevel sl ? sl.getGameTime() : 0L;
        if (now < poweredUntil) {
            if (consume) markWorking(70);
            return "";
        }
        var powerPorts = executorPortsOfType(StationBlocks.POWER.get());
        long totalStored = 0;
        for (var pe : powerPorts) totalStored += pe.stored;
        int needed = WorkstationRules.EXEC_OPERATION_FE;
        if (powerPorts.isEmpty() || totalStored < needed) return "AI 执行单元缺少电力（电源端口至少需 " + needed + " FE）";
        if (consume) {
            int rem = needed;
            for (var pe : powerPorts) {
                if (rem <= 0) break;
                int take = Math.min(pe.stored, rem);
                if (take > 0) {
                    pe.stored -= take;
                    rem -= take;
                    pe.setChanged();
                }
            }
            poweredUntil = now + 20;
            setChanged();
            markWorking(70);
        }
        return "";
    }

    public boolean executorReady() {
        return isExecutionController() && executorSupply(false).isEmpty();
    }

    static boolean isEngineeringTool(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(EXECUTOR_TOOLS) || stack.has(net.minecraft.core.component.DataComponents.TOOL)
            || stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.AXES) || stack.is(ItemTags.SHOVELS)
            || stack.is(ItemTags.HOES) || stack.is(ItemTags.SWORDS));
    }

    /** Returns all online AI Execution Units linked to this server (or its cluster) via data cable or wireless! */
    public List<StationEntity> linkedExecutors() {
        if (!(level instanceof ServerLevel serverLevel)) return List.of();
        if (isExecutionController()) return executorReady() ? List.of(this) : List.of();
        if (grade() <= 0) return List.of();
        return StationGrid.get(serverLevel).linkedExecutors(serverLevel, this);
    }

    public List<StationEntity> allLinkedExecutorsIncludingOffline() {
        if (!(level instanceof ServerLevel serverLevel)) return List.of();
        if (isExecutionController()) return executorGrade() > 0 ? List.of(this) : List.of();
        if (grade() <= 0) return List.of();
        return StationGrid.get(serverLevel).discoverExecutors(serverLevel, this, false);
    }

    public List<StationEntity> droneBays(int grade) {
        if (isExecutionController()) return executorDroneBays();
        List<StationEntity> bays = new ArrayList<>();
        for (var exec : linkedExecutors()) bays.addAll(exec.executorDroneBays());
        return bays;
    }

    public int droneCount(int grade) {
        if (isExecutionController()) return executorDroneCount();
        int total = 0;
        for (var exec : linkedExecutors()) total += exec.executorDroneCount();
        return total;
    }

    public int droneCapacity(int grade) {
        if (isExecutionController()) return executorDroneCapacity();
        var execs = linkedExecutors();
        if (execs.isEmpty()) return 288;
        int cap = 0;
        for (var exec : execs) cap += exec.executorDroneCapacity();
        return cap;
    }

    public StationEntity bestLaunchExecutor(BlockPos target) {
        if (isExecutionController()) return executorReady() ? this : null;
        StationEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (var exec : linkedExecutors()) {
            if (exec.executorDroneCount() <= 0 && best != null) continue;
            double d = target == null ? 0.0 : exec.getBlockPos().distSqr(target);
            if (best == null || (exec.executorDroneCount() > 0 && best.executorDroneCount() <= 0) || d < bestDist) {
                best = exec;
                bestDist = d;
            }
        }
        return best;
    }

    public BlockPos droneLaunchPos(BlockPos target) {
        StationEntity exec = bestLaunchExecutor(target);
        if (exec != null) return exec.executorDroneLaunchPos();
        return worldPosition.above(3);
    }

    public BlockPos droneLaunchPos() {
        return droneLaunchPos(null);
    }

    boolean hasLocalChip(StationChip chip) {
        return items.get(SUBAGENT_SLOT).is(chip.item());
    }


    public String supply(int tier) { return supply(tier,false); }

    String supply(int tier,boolean consume) {
        int grade = grade();
        if (grade == 0) {
            int st = structuralTier();
            if (st >= 1) {
                var counts = countPorts(1);
                var rule = WorkstationRules.portRule(1);
                if (counts.total() > rule.maxTotalPorts()) {
                    return "工作站外壳端口过多（当前 " + counts.total() + " 个，Ⅰ级上限 " + rule.maxTotalPorts() + " 个），请保留足够机柜外壳";
                }
                return "工作站端口数量不足：Ⅰ级至少需 电源×" + rule.minPower() + "、冷却×" + rule.minCoolant()
                    + "、物品交换×" + rule.minExchange() + "（当前 电×" + counts.power() + " 冷×" + counts.coolant()
                    + " 物×" + counts.exchange() + "，可放置在任意外壳位置）";
            }
            Direction front = frontOf(getBlockState());
            for (PartSpec part : blueprint(front)) {
                BlockPos pos = cell(part.side(), part.up(), part.depth());
                Block actual = (level != null && level.hasChunkAt(pos)) ? level.getBlockState(pos).getBlock() : null;
                boolean ok = actual != null && (isFlexibleShellSlot(part.block()) ? isFlexibleShellSlot(actual) : actual == part.block());
                if (!ok) {
                    return "工作站结构不完整：缺少 " + part.block().getName().getString() + "（" + pos.toShortString() + "）";
                }
            }
            return "工作站结构不完整，请检查终端朝向及机柜各层";
        }
        return power(tier >= 3 ? grade : 1, 1, consume);
    }

    public String consumeLoad(int units) {
        int grade = grade();
        if (grade == 0) return "工作站结构不完整";
        if (units < 1 || units > WorkstationRules.capacity(grade)) return "机柜负载超限";
        return power(grade, units, true);
    }

    String power(int grade, boolean consume) {
        return power(grade, WorkstationRules.capacity(grade), consume);
    }

    public String power(int grade, int units, boolean consume) {
        return power(grade, units, consume, null);
    }

    record PowerShortage(String kind, long amount) {}

    String power(int grade, int units, boolean consume, List<PowerShortage> shortages) {
        long now = ((ServerLevel) level).getGameTime();
        int cap = Math.max(1, WorkstationRules.capacity(grade));
        int targetUnits = Math.max(1, units);
        int alreadyBilled = (now < poweredUntil && paidGrade == grade) ? billedUnits : 0;
        if (now < poweredUntil && paidGrade >= grade && targetUnits <= alreadyBilled) {
            if (consume) markWorking(80);
            return "";
        }

        List<StationEntity> powerPorts = portsOfType(grade, StationBlocks.POWER.get());
        List<StationEntity> coolantPorts = portsOfType(grade, StationBlocks.COOLANT.get());
        int fullEnergy = WorkstationRules.energy(grade);
        int fullWater = 81 * WorkstationRules.waterMb(grade);
        int neededEnergy = Math.toIntExact(Math.ceilDiv((long) fullEnergy * targetUnits, cap) - Math.ceilDiv((long) fullEnergy * alreadyBilled, cap));
        int neededWater = Math.toIntExact(Math.ceilDiv((long) fullWater * targetUnits, cap) - Math.ceilDiv((long) fullWater * alreadyBilled, cap));

        long totalStored = 0;
        for (var pe : powerPorts) totalStored += pe.stored;
        long totalCold = 0;
        long totalHotRoom = 0;
        for (var ce : coolantPorts) {
            totalCold += ce.water;
            totalHotRoom += (ce.fluidCapacity() - ce.hotWater);
        }

        String reason = "";
        if (powerPorts.isEmpty() || totalStored < neededEnergy) {
            reason = "电源输入端口缺少电力";
            if (shortages != null) shortages.add(new PowerShortage("power", Math.max(0, neededEnergy - totalStored)));
        }
        if (coolantPorts.isEmpty() || totalCold < neededWater) {
            if (reason.isEmpty()) reason = "冷却端口缺少冷却水";
            if (shortages != null) shortages.add(new PowerShortage("cold", Math.ceilDiv(Math.max(0, neededWater - totalCold), 81)));
        }
        if (totalHotRoom < neededWater) {
            if (reason.isEmpty()) reason = "热水输出仓已满，请排出热水";
            if (shortages != null) shortages.add(new PowerShortage("hot", Math.ceilDiv(neededWater - totalHotRoom, 81)));
        }
        if (!reason.isEmpty()) return reason;
        if (consume) {
            int remEnergy = neededEnergy;
            for (var pe : powerPorts) {
                if (remEnergy <= 0) break;
                int take = Math.min(pe.stored, remEnergy);
                if (take > 0) {
                    pe.stored -= take;
                    remEnergy -= take;
                    pe.setChanged();
                }
            }
            int remCold = neededWater;
            for (var ce : coolantPorts) {
                if (remCold <= 0) break;
                int take = Math.min(ce.water, remCold);
                if (take > 0) {
                    ce.water -= take;
                    remCold -= take;
                    ce.setChanged();
                }
            }
            int remHot = neededWater;
            for (var ce : coolantPorts) {
                if (remHot <= 0) break;
                int room = ce.fluidCapacity() - ce.hotWater;
                int put = Math.min(room, remHot);
                if (put > 0) {
                    ce.hotWater += put;
                    remHot -= put;
                    ce.setChanged();
                }
            }
            if (now >= poweredUntil || paidGrade != grade) {
                poweredUntil = now + 20;
                paidGrade = grade;
            }
            billedUnits = Math.max(alreadyBilled, targetUnits);
            setChanged();
            markWorking(80);
        }
        return "";
    }

    ItemStack miningTool(BlockState state) {
        List<StationEntity> toolHosts = isExecutionController() ? List.of(this) : linkedExecutors();
        var requiredType = state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE) ? ItemTags.PICKAXES
            : state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_AXE) ? ItemTags.AXES
            : state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_SHOVEL) ? ItemTags.SHOVELS
            : state.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_HOE) ? ItemTags.HOES : null;
        ItemStack best = ItemStack.EMPTY;
        for (StationEntity host : toolHosts) {
            for (ItemStack tool : host.items) {
                if (!isEngineeringTool(tool)) continue;
                if (requiredType != null && !tool.is(requiredType) && tool.getDestroySpeed(state) <= 1 && !tool.isCorrectToolForDrops(state)) continue;
                boolean correct = tool.isCorrectToolForDrops(state);
                boolean previousCorrect = !best.isEmpty() && best.isCorrectToolForDrops(state);
                if (best.isEmpty() || (correct && !previousCorrect) || (correct == previousCorrect && tool.getDestroySpeed(state) > best.getDestroySpeed(state))) best = tool;
            }
        }
        return best;
    }

    public StationEntity miningToolHost(ItemStack chosenTool) {
        if (chosenTool.isEmpty()) return null;
        List<StationEntity> toolHosts = isExecutionController() ? List.of(this) : linkedExecutors();
        for (StationEntity host : toolHosts) {
            for (ItemStack s : host.items) if (s == chosenTool) return host;
        }
        return null;
    }

    public boolean isMultiblockController() {
        BlockState s = getBlockState();
        return s.is(StationBlocks.TERMINAL.get()) || s.is(StationBlocks.EXECUTION_UNIT.get());
    }

    public boolean withinInfluenceOf(BlockPos p) {
        return Math.abs(p.getX() - worldPosition.getX()) <= 6
            && p.getY() >= worldPosition.getY() - 1
            && p.getY() <= worldPosition.getY() + 6
            && Math.abs(p.getZ() - worldPosition.getZ()) <= 6;
    }

    public int visualGrade() {
        if (visualGrade > 0) return visualGrade;
        BlockState s = getBlockState();
        if (s.hasProperty(StationBlocks.FORMED) && s.getValue(StationBlocks.FORMED)) {
            return isExecutionController() ? 1 : Math.max(1, grade());
        }
        return 0;
    }
    public boolean visualOnline() { return visualOnline; }
    public String screenModel() { return screenModel; }
    public boolean visualWorking() { return visualWorking; }
    public int visualLoadPct() { return visualLoadPct; }
    public boolean visualWireless() { return visualWireless; }

    public void markWorking(int durationTicks) {
        if (!(level instanceof ServerLevel server)) return;
        long target = server.getGameTime() + Math.max(20, durationTicks);
        if (target > workingUntil) {
            workingUntil = target;
            setChanged();
        }
        if (!visualWorking) {
            syncVisualState(server, false);
        }
    }

    private java.util.Set<BlockPos> activeFormedPositions(int targetGrade) {
        if (targetGrade <= 0) return java.util.Set.of();
        Direction front = frontOf(getBlockState());
        java.util.Set<BlockPos> set = new java.util.HashSet<>();
        if (isExecutionController()) {
            for (var spec : executorBlueprint(front)) {
                set.add(offset(worldPosition, front, spec.side(), spec.up(), spec.depth()));
            }
            if (wireless()) set.add(executorWirelessPos(worldPosition, front));
        } else {
            for (var spec : blueprintForGrade(front, Math.clamp(targetGrade, 1, 3))) {
                set.add(offset(worldPosition, front, spec.side(), spec.up(), spec.depth()));
            }
            if (wireless()) set.add(wirelessPos(worldPosition, front));
        }
        return set;
    }

    private java.util.Set<BlockPos> maxPossiblePositions() {
        Direction front = frontOf(getBlockState());
        java.util.Set<BlockPos> set = new java.util.HashSet<>();
        if (isExecutionController()) {
            for (var spec : executorBlueprint(front)) {
                set.add(offset(worldPosition, front, spec.side(), spec.up(), spec.depth()));
            }
            set.add(executorWirelessPos(worldPosition, front));
            set.add(offset(worldPosition, front, 0, 3, 0));
            set.add(worldPosition.above(3));
        } else {
            for (var spec : blueprintForGrade(front, 3)) {
                set.add(offset(worldPosition, front, spec.side(), spec.up(), spec.depth()));
            }
            set.add(wirelessPos(worldPosition, front));
            set.add(worldPosition.above(3));
        }
        return set;
    }

    private boolean claimedByOtherController(ServerLevel server, BlockPos targetPos) {
        int minCx = (targetPos.getX() - 6) >> 4, maxCx = (targetPos.getX() + 6) >> 4;
        int minCz = (targetPos.getZ() - 6) >> 4, maxCz = (targetPos.getZ() + 6) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var chunk = server.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (var be : chunk.getBlockEntities().values()) {
                    if (be == this || !(be instanceof StationEntity other) || !other.isMultiblockController()) continue;
                    int og = other.isExecutionController() ? other.executorGrade() : other.grade();
                    if (og > 0 && other.activeFormedPositions(og).contains(targetPos)) return true;
                }
            }
        }
        return false;
    }

    public void unformAll(ServerLevel server) {
        StationBlocks.UPDATING_FORMED.set(true);
        try {
            for (BlockPos p : maxPossiblePositions()) {
                if (p.equals(worldPosition) || !server.hasChunkAt(p)) continue;
                if (claimedByOtherController(server, p)) continue;
                BlockState cur = server.getBlockState(p);
                if (cur.hasProperty(StationBlocks.FORMED) && cur.getValue(StationBlocks.FORMED)) {
                    server.setBlock(p, cur.setValue(StationBlocks.FORMED, false), 3);
                }
            }
        } finally {
            StationBlocks.UPDATING_FORMED.set(false);
        }
        visualGrade = 0;
        visualOnline = false;
        visualWorking = false;
    }

    public void refreshMultiblockFormation(ServerLevel server) {
        if (!isMultiblockController()) return;
        int targetGrade = isExecutionController() ? executorGrade() : grade();
        java.util.Set<BlockPos> activeSet = activeFormedPositions(targetGrade);
        StationBlocks.UPDATING_FORMED.set(true);
        try {
            for (BlockPos p : maxPossiblePositions()) {
                if (!server.hasChunkAt(p)) continue;
                BlockState cur = server.getBlockState(p);
                if (!cur.hasProperty(StationBlocks.FORMED)) continue;
                boolean wantFormed = activeSet.contains(p);
                if (!wantFormed && claimedByOtherController(server, p)) continue;
                if (cur.getValue(StationBlocks.FORMED) != wantFormed) {
                    server.setBlock(p, cur.setValue(StationBlocks.FORMED, wantFormed), 3);
                }
            }
        } finally {
            StationBlocks.UPDATING_FORMED.set(false);
        }
        syncVisualState(server, false);
    }

    public void syncVisualState(ServerLevel server, boolean forcePacket) {
        if (!isMultiblockController()) return;
        long now = server.getGameTime();
        int g = isExecutionController() ? executorGrade() : grade();
        boolean wl = g > 0 && wireless();
        boolean online;
        boolean working;
        int loadPct = 0;
        if (g <= 0) {
            online = false;
            working = false;
        } else if (isExecutionController()) {
            online = executorSupply(false).isEmpty();
            working = online && (now < workingUntil || ClientDroneActiveCheck.anyRobotOnExecutor(server, this));
            loadPct = working ? 100 : (online ? 15 : 0);
        } else {
            int tier = SurvivalAccess.settings(server.getServer()).tier;
            online = tier <= 1 ? power(g, 1, false).isEmpty() : supply(tier, false).isEmpty();
            int sessionLoad = StationSessions.serverActiveLoad(server, this);
            int cap = Math.max(1, WorkstationRules.capacity(g));
            working = (sessionLoad > 0) || (now < workingUntil);
            if (sessionLoad > 0) {
                loadPct = Math.clamp((sessionLoad * 100) / cap, 25, 100);
            } else if (working) {
                loadPct = 75;
            } else if (online) {
                loadPct = 15;
            }
        }
        String model = g > 0 && !isExecutionController() ? StationSessions.screenModel(server, worldPosition) : "";
        boolean changed = !model.equals(screenModel) || (g != visualGrade)
            || (online != visualOnline)
            || (working != visualWorking)
            || (loadPct != visualLoadPct)
            || (wl != visualWireless);
        if (changed || forcePacket) {
            screenModel = model;
            visualGrade = g;
            visualOnline = online;
            visualWorking = working;
            visualLoadPct = loadPct;
            visualWireless = wl;
            setChanged();
            BlockState cur = server.getBlockState(worldPosition);
            server.sendBlockUpdated(worldPosition, cur, cur, 3);
        }
    }

    public void serverControllerTick(ServerLevel server, BlockState current) {
        long phase = server.getGameTime() + worldPosition.asLong();
        if (phase % 5 == 0) {
            refreshMultiblockFormation(server);
        }
        if (phase % 20 == 0) {
            if (current.is(StationBlocks.EXECUTION_UNIT.get())) StationGrid.get(server).updateExecutor(server, this);
            else StationGrid.get(server).update(server, this);
        }
    }

    public void clientControllerTick(net.minecraft.world.level.Level world, BlockPos pos, BlockState current) {
        int g = visualGrade();
        if (clientLastFormedGrade >= 0 && g > clientLastFormedGrade) {
            world.playLocalSound(pos.getX() + 0.5, pos.getY() + 1.5, pos.getZ() + 0.5,
                net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE, net.minecraft.sounds.SoundSource.BLOCKS, 0.75f, 1.25f, false);
        }
        clientLastFormedGrade = g;
    }

    private static final class ClientDroneActiveCheck {
        static boolean anyRobotOnExecutor(ServerLevel server, StationEntity exec) {
            for (var sp : server.players()) {
                var fake = FakePlayerService.activeActor(sp.getUUID());
                if (fake != null && fake.serverLevel() == server
                        && fake.blockPosition().distSqr(exec.getBlockPos()) <= 64.0 * 64.0) {
                    return true;
                }
            }
            return false;
        }
    }
}

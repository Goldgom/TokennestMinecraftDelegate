package top.goldgom.aibotassist;

import dev.architectury.registry.CreativeTabRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class StationBlocks {
    public static final net.minecraft.world.level.block.state.properties.BooleanProperty FORMED =
        net.minecraft.world.level.block.state.properties.BooleanProperty.create("formed");
    public static final ThreadLocal<Boolean> UPDATING_FORMED = ThreadLocal.withInitial(() -> false);

    static final DeferredRegister<Block> BLOCKS = DeferredRegister.create("aibotassist", Registries.BLOCK);
    static final DeferredRegister<Item> ITEMS = DeferredRegister.create("aibotassist", Registries.ITEM);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create("aibotassist", Registries.BLOCK_ENTITY_TYPE);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create("aibotassist", Registries.CREATIVE_MODE_TAB);

    private static final VoxelShape COLUMN_SHAPE = Shapes.or(
        Block.box(4, 0, 4, 12, 16, 12),
        Block.box(2, 0, 2, 14, 2, 14),
        Block.box(1, 4, 1, 15, 6, 15),
        Block.box(1, 7, 1, 15, 9, 15),
        Block.box(1, 10, 1, 15, 12, 15),
        Block.box(2, 14, 2, 14, 16, 14)
    );
    private static final VoxelShape CORE_SHAPE = Shapes.or(
        Block.box(2, 0, 2, 14, 3, 14),
        Block.box(2, 13, 2, 14, 16, 14),
        Block.box(4, 4, 4, 12, 12, 12),
        Block.box(2, 3, 2, 4, 13, 4),
        Block.box(12, 3, 2, 14, 13, 4),
        Block.box(2, 3, 12, 4, 13, 14),
        Block.box(12, 3, 12, 14, 13, 14)
    );
    private static final VoxelShape WIRELESS_SHAPE = Shapes.or(
        Block.box(1, 0, 1, 15, 3, 15),
        Block.box(3, 3, 3, 13, 5, 13),
        Block.box(6, 5, 6, 10, 12, 10),
        Block.box(2, 7, 7, 14, 10, 9),
        Block.box(7, 7, 2, 9, 10, 14),
        Block.box(5, 12, 5, 11, 16, 11)
    );
    private static final VoxelShape DRONE_CTRL_SHAPE = Shapes.or(
        Block.box(0, 0, 0, 16, 10, 16),
        Block.box(3, 10, 3, 13, 14, 13),
        Block.box(6, 14, 6, 10, 16, 10)
    );
    private static final VoxelShape VISION_SHAPE = Shapes.or(
        Block.box(1, 0, 1, 15, 5, 15),
        Block.box(3, 5, 3, 13, 15, 13)
    );
    private static final VoxelShape CRYO_SHAPE = Shapes.or(
        Block.box(1, 0, 1, 15, 16, 15),
        Block.box(0, 3, 0, 16, 5, 16),
        Block.box(0, 11, 0, 16, 13, 16)
    );
    private static final VoxelShape ANDROID_BAY_SHAPE = Shapes.or(
        Block.box(1, 0, 1, 15, 3, 15),
        Block.box(1, 13, 1, 15, 16, 15),
        Block.box(3, 3, 3, 13, 13, 13),
        Block.box(1, 3, 1, 3, 13, 3),
        Block.box(13, 3, 1, 15, 13, 3),
        Block.box(1, 3, 13, 3, 13, 15),
        Block.box(13, 3, 13, 15, 13, 15)
    );
    private static final VoxelShape SERVO_SHAPE = Shapes.or(
        Block.box(0, 0, 0, 16, 6, 16),
        Block.box(3, 6, 3, 13, 15, 13)
    );
    private static final VoxelShape GLASS_SHAPE = Block.box(1, 0, 1, 15, 16, 15);
    private static final VoxelShape TERMINAL_NORTH = Shapes.or(Block.box(0, 0, 0, 16, 8, 16), Block.box(0, 8, 3, 16, 16, 16), Block.box(0, 14, 1, 16, 16, 3));
    private static final VoxelShape TERMINAL_SOUTH = Shapes.or(Block.box(0, 0, 0, 16, 8, 16), Block.box(0, 8, 0, 16, 16, 13), Block.box(0, 14, 13, 16, 16, 15));
    private static final VoxelShape TERMINAL_WEST  = Shapes.or(Block.box(0, 0, 0, 16, 8, 16), Block.box(3, 8, 0, 16, 16, 16), Block.box(1, 14, 0, 3, 16, 16));
    private static final VoxelShape TERMINAL_EAST  = Shapes.or(Block.box(0, 0, 0, 16, 8, 16), Block.box(0, 8, 0, 13, 16, 16), Block.box(13, 14, 0, 15, 16, 16));

    public static final RegistrySupplier<Block> EXTRACTOR = transport("water_extractor");
    public static final RegistrySupplier<Block> PUMP = transport("water_pump");
    public static final RegistrySupplier<Block> PIPE = transport("fluid_pipe");

    public static final RegistrySupplier<Block> TERMINAL = portPart("operation_terminal", 7, true);
    public static final RegistrySupplier<Block> COMPUTE = facingPart("ascend_compute", 4);
    public static final RegistrySupplier<Block> ROBOT = facingPart("micro_robot", 4);
    public static final RegistrySupplier<Block> MANAGEMENT = facingPart("power_management", 6);
    public static final RegistrySupplier<Block> POWER = portPart("energy_input", 3, false);
    public static final RegistrySupplier<Block> COOLANT = portPart("cooling_port", 3, false);
    public static final RegistrySupplier<Block> WIRELESS = shapedPart("wireless_controller", WIRELESS_SHAPE, 11, SoundType.NETHERITE_BLOCK);

    // Specialized AI Functional & Structural Server Blocks
    public static final RegistrySupplier<Block> DRONE_CONTROLLER = shapedPart("drone_controller", DRONE_CTRL_SHAPE, 10, SoundType.NETHERITE_BLOCK);
    public static final RegistrySupplier<Block> DRONE_BAY = portPart("drone_bay", 5, false);
    public static final RegistrySupplier<Block> VISION_SENSOR = shapedPart("vision_sensor", VISION_SHAPE, 8, SoundType.AMETHYST);
    public static final RegistrySupplier<Block> MEMORY_VAULT = litChassisPart("memory_vault", 7);
    public static final RegistrySupplier<Block> NEURAL_BUS = litChassisPart("neural_bus", 9);
    public static final RegistrySupplier<Block> CRYO_CONDENSER = shapedPart("cryo_condenser", CRYO_SHAPE, 6, SoundType.COPPER);

    public static final RegistrySupplier<Block> CASING = chassisPart("server_casing");
    public static final RegistrySupplier<Block> COLUMN = shapedPart("cooling_column", COLUMN_SHAPE, 6, SoundType.COPPER);
    public static final RegistrySupplier<Block> GLASS = glassPart("server_glass");
    public static final RegistrySupplier<Block> CORE = shapedPart("matrix_core", CORE_SHAPE, 15, SoundType.NETHERITE_BLOCK);

    public static final RegistrySupplier<Block> INTERFACE = chassisPart("data_interface");
    public static final RegistrySupplier<Block> DATA_PIPE = cablePart("data_link");
    public static final RegistrySupplier<Block> DATA_MODULE = dataModulePart("data_module");
    public static final RegistrySupplier<Block> EXECUTION_UNIT = portPart("execution_unit", 7, true);
    public static final RegistrySupplier<Block> ANDROID_BAY = shapedPart("android_bay", ANDROID_BAY_SHAPE, 10, SoundType.NETHERITE_BLOCK);
    public static final RegistrySupplier<Block> SERVO_ACTUATOR = facingShapedPart("servo_actuator", SERVO_SHAPE, 6);
    public static final RegistrySupplier<Block> ACTUATOR_CASING = chassisPart("actuator_casing");
    public static final RegistrySupplier<Block> ACTUATOR_GLASS = glassPart("actuator_glass");
    public static final RegistrySupplier<Item> CRAFTING_MODULE = ITEMS.register("crafting_module",
        () -> new CraftingModuleItem(new Item.Properties().stacksTo(1)));
    public static final RegistrySupplier<Block> REDSTONE_EXECUTOR = BLOCKS.register("redstone_executor",
        () -> new WirelessRedstone.NodeBlock(machineProps(2, SoundType.COPPER, false)));
    public static final RegistrySupplier<Item> REDSTONE_EXECUTOR_ITEM = ITEMS.register("redstone_executor",
        () -> new BlockItem(REDSTONE_EXECUTOR.get(), new Item.Properties()));
    static final RegistrySupplier<BlockEntityType<WirelessRedstone>> REDSTONE_ENTITY = ENTITIES.register("redstone_executor",
        () -> BlockEntityType.Builder.of(WirelessRedstone::new, REDSTONE_EXECUTOR.get()).build(null));

    public static final RegistrySupplier<Block> EXCHANGE = portPart("item_exchange", 3, false);
    public static final RegistrySupplier<Block> GENERATOR = generatorPart("thermal_generator");
    public static final RegistrySupplier<Block> ENERGY_PIPE = utilityPipe("energy_pipe");
    public static final RegistrySupplier<Block> ITEM_PIPE = utilityPipe("item_pipe");

    public static final RegistrySupplier<Item> GUIDE_BOOK = ITEMS.register("guide_book",
        () -> new Handbook.GuideBookItem(new Item.Properties().stacksTo(1).rarity(Rarity.UNCOMMON)));
    public static final RegistrySupplier<Item> CREATIVE_REMOTE = ITEMS.register("creative_terminal",
        () -> new CreativeTerminalItem(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)));
    public static final RegistrySupplier<Item> REMOTE = ITEMS.register("wireless_terminal",
        () -> new Item(new Item.Properties().stacksTo(1)) {
            @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
                var stack=player.getItemInHand(hand);
                if (player instanceof ServerPlayer sp) SurvivalAccess.openWireless(sp,stack);
                return InteractionResultHolder.sidedSuccess(stack,level.isClientSide);
            }
        });
    public static final RegistrySupplier<Item> DRONE = ITEMS.register("swarm_drone",
        () -> new SwarmDroneItem(new Item.Properties().stacksTo(16)));

    public static final RegistrySupplier<BlockEntityType<StationEntity>> ENTITY = ENTITIES.register("workstation",
        () -> BlockEntityType.Builder.of(StationEntity::new,
            TERMINAL.get(), POWER.get(), COOLANT.get(), DRONE_BAY.get(),
            DATA_MODULE.get(), EXCHANGE.get(), EXECUTION_UNIT.get(), GENERATOR.get(), ENERGY_PIPE.get(), ITEM_PIPE.get(),
            EXTRACTOR.get(), PUMP.get(), PIPE.get()).build(null));

    public static final RegistrySupplier<CreativeModeTab> MACHINES_TAB = TABS.register("machines", () ->
        CreativeTabRegistry.create(builder -> {
            builder.title(Component.translatable("itemGroup.aibotassist.machines"));
            builder.icon(() -> new ItemStack(TERMINAL.get()));
            builder.displayItems((params, out) -> {
                out.accept(GUIDE_BOOK.get());
                out.accept(CREATIVE_REMOTE.get());
                out.accept(REMOTE.get());
                out.accept(StationChip.ORCHESTRATION.item());

                out.accept(TERMINAL.get());
                out.accept(COMPUTE.get());
                out.accept(MEMORY_VAULT.get());
                out.accept(MANAGEMENT.get());
                out.accept(POWER.get());
                out.accept(COOLANT.get());
                out.accept(WIRELESS.get());

                out.accept(CORE.get());
                out.accept(DATA_MODULE.get());
                out.accept(EXCHANGE.get());
                out.accept(NEURAL_BUS.get());
                out.accept(CRYO_CONDENSER.get());
                out.accept(INTERFACE.get());
                out.accept(DATA_PIPE.get());
                out.accept(CASING.get());
                out.accept(COLUMN.get());
                out.accept(GLASS.get());

                out.accept(HotWater.BUCKET.get());
                out.accept(HotWater.BOTTLE.get());
                out.accept(GENERATOR.get());
                out.accept(ENERGY_PIPE.get());
                out.accept(ITEM_PIPE.get());
                if (!hideWaterEquipment()) {
                    out.accept(EXTRACTOR.get());
                    out.accept(PUMP.get());
                    out.accept(PIPE.get());
                }
            });
        }));

    public static final RegistrySupplier<CreativeModeTab> EXECUTION_TAB = TABS.register("execution", () ->
        CreativeTabRegistry.create(builder -> {
            builder.title(Component.translatable("itemGroup.aibotassist.execution"));
            builder.icon(() -> new ItemStack(EXECUTION_UNIT.get()));
            builder.displayItems((params, out) -> {
                out.accept(EXECUTION_UNIT.get());
                out.accept(REDSTONE_EXECUTOR_ITEM.get());
                out.accept(ANDROID_BAY.get());
                out.accept(SERVO_ACTUATOR.get());
                out.accept(DRONE_CONTROLLER.get());
                out.accept(DRONE_BAY.get());
                out.accept(ROBOT.get());
                out.accept(VISION_SENSOR.get());
                out.accept(ACTUATOR_CASING.get());
                out.accept(ACTUATOR_GLASS.get());
                out.accept(POWER.get());
                out.accept(EXCHANGE.get());
                out.accept(INTERFACE.get());
                out.accept(DATA_PIPE.get());
                out.accept(WIRELESS.get());
                out.accept(DRONE.get());
                out.accept(CRAFTING_MODULE.get());
            });
        }));

    public static boolean hideWaterEquipment() {
        return dev.architectury.platform.Platform.isModLoaded("create") || dev.architectury.platform.Platform.isModLoaded("mekanism");
    }

    private static RegistrySupplier<Block> transport(String name) {
        var block = BLOCKS.<Block>register(name, () -> new WaterTransport(
            BlockBehaviour.Properties.ofFullCopy(Blocks.COPPER_BLOCK).noOcclusion()));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    private static RegistrySupplier<Block> cablePart(String name) {
        var block = BLOCKS.<Block>register(name, () -> new DataCableBlock(machineProps(4, SoundType.COPPER, true)));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    private static RegistrySupplier<Block> utilityPipe(String name) {
        var block = BLOCKS.<Block>register(name, () -> new UtilityPipe(BlockBehaviour.Properties.ofFullCopy(Blocks.COPPER_BLOCK).noOcclusion()));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    private static RegistrySupplier<Block> dataModulePart(String name) {
        var block = BLOCKS.<Block>register(name, () -> new DataModuleBlock(machineProps(6, SoundType.NETHERITE_BLOCK, false)));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties().stacksTo(1)));
        return block;
    }

    private static RegistrySupplier<Block> generatorPart(String name) {
        var block = BLOCKS.<Block>register(name, () -> new GeneratorBlock(machineProps(7, SoundType.NETHERITE_BLOCK, false)));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    private static RegistrySupplier<Item> item(String name) {
        return ITEMS.register(name, () -> new Item(new Item.Properties().stacksTo(1)));
    }

    private static void registerChip(StationChip chip) {
        ITEMS.register(chip.id(), () -> new ChipItem(chip, new Item.Properties().stacksTo(1)));
    }

    private static BlockBehaviour.Properties machineProps(int light, SoundType sound, boolean nonOccluding) {
        var props = BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
            .strength(3.5f, 6.0f)
            .sound(sound)
            .lightLevel(s -> light);
        return nonOccluding ? props.noOcclusion() : props;
    }

    private static final java.util.Set<String> PORT_TOOLTIP_BLOCKS = java.util.Set.of(
        "energy_input", "cooling_port", "item_exchange", "data_interface"
    );

    private static BlockItem createBlockItem(Block block, String name) {
        if (PORT_TOOLTIP_BLOCKS.contains(name)) {
            return new BlockItem(block, new Item.Properties()) {
                @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                    tooltip.add(Component.translatable("block.aibotassist." + name + ".limit").withStyle(ChatFormatting.AQUA));
                    tooltip.add(Component.translatable("aibotassist.port.shell_hint").withStyle(ChatFormatting.GRAY));
                }
            };
        }
        return new BlockItem(block, new Item.Properties());
    }

    private static RegistrySupplier<Block> chassisPart(String name) {
        return litChassisPart(name, 0);
    }

    private static RegistrySupplier<Block> litChassisPart(String name, int light) {
        var block = BLOCKS.<Block>register(name, () -> new FormableBlock(machineProps(light, SoundType.NETHERITE_BLOCK, false)));
        ITEMS.register(name, () -> createBlockItem(block.get(), name));
        return block;
    }

    static void notifyNearbyControllers(Level level, BlockPos changedPos) {
        if (level.isClientSide || UPDATING_FORMED.get() || !(level instanceof net.minecraft.server.level.ServerLevel server)) return;
        int minCx = (changedPos.getX() - 6) >> 4, maxCx = (changedPos.getX() + 6) >> 4;
        int minCz = (changedPos.getZ() - 6) >> 4, maxCz = (changedPos.getZ() + 6) >> 4;
        java.util.List<StationEntity> controllers = new java.util.ArrayList<>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var chunk = server.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (var be : chunk.getBlockEntities().values()) {
                    if (be instanceof StationEntity se && se.isMultiblockController() && se.withinInfluenceOf(changedPos)) {
                        controllers.add(se);
                    }
                }
            }
        }
        for (var se : controllers) {
            se.refreshMultiblockFormation(server);
        }
    }

    private static RegistrySupplier<Block> facingPart(String name, int light) {
        var block = BLOCKS.<Block>register(name, () -> new FacingModule(machineProps(light, SoundType.NETHERITE_BLOCK, false)));
        ITEMS.register(name, () -> createBlockItem(block.get(), name));
        return block;
    }

    private static RegistrySupplier<Block> portPart(String name, int light, boolean consoleShape) {
        var block = BLOCKS.<Block>register(name, () -> new Port(machineProps(light, SoundType.NETHERITE_BLOCK, consoleShape), consoleShape));
        ITEMS.register(name, () -> createBlockItem(block.get(), name));
        return block;
    }

    private static RegistrySupplier<Block> facingShapedPart(String name, VoxelShape shape, int light) {
        var block = BLOCKS.<Block>register(name, () -> new FacingShapedModule(machineProps(light, SoundType.NETHERITE_BLOCK, true), shape));
        ITEMS.register(name, () -> createBlockItem(block.get(), name));
        return block;
    }

    private static RegistrySupplier<Block> shapedPart(String name, VoxelShape shape, int light, SoundType sound) {
        var block = BLOCKS.<Block>register(name, () -> new ShapedModule(machineProps(light, sound, true), shape));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    private static RegistrySupplier<Block> glassPart(String name) {
        var block = BLOCKS.<Block>register(name, () -> new ViewportGlass(
            BlockBehaviour.Properties.ofFullCopy(Blocks.GLASS)
                .strength(3.0f, 6.0f)
                .sound(SoundType.GLASS)
                .noOcclusion()
                .isViewBlocking((s, g, p) -> false)
                .isSuffocating((s, g, p) -> false)));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    public static void register() {
        registerChip(StationChip.ORCHESTRATION);
        HotWater.register();
        BLOCKS.register();
        ITEMS.register();
        ENTITIES.register();
        TABS.register();
    }

    private static final class ChipItem extends Item {
        private final StationChip chip;
        ChipItem(StationChip chip, Properties properties) {
            super(properties);
            this.chip = chip;
        }
        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.aibotassist." + chip.id() + ".desc").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("aibotassist.chip.server_hint").withStyle(ChatFormatting.GRAY));
        }
    }

    private static final class CraftingModuleItem extends Item {
        CraftingModuleItem(Properties properties) { super(properties); }
        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.aibotassist.crafting_module.desc").withStyle(ChatFormatting.AQUA));
        }
    }

    private static final class SwarmDroneItem extends Item {
        SwarmDroneItem(Properties properties) { super(properties); }
        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.aibotassist.swarm_drone.desc1").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("item.aibotassist.swarm_drone.desc2").withStyle(ChatFormatting.GRAY));
        }
    }

    private static class FormableBlock extends Block {
        FormableBlock(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(FORMED, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FORMED);
        }
        @Override protected RenderShape getRenderShape(BlockState state) {
            return state.getValue(FORMED) ? RenderShape.ENTITYBLOCK_ANIMATED : RenderShape.MODEL;
        }
        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
            super.onPlace(state, level, pos, old, moving);
            if (!old.is(this)) notifyNearbyControllers(level, pos);
        }
        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            super.onRemove(state, level, pos, next, moving);
            if (!state.is(next.getBlock())) notifyNearbyControllers(level, pos);
        }
    }

    private static class FacingModule extends FormableBlock {
        FacingModule(BlockBehaviour.Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).setValue(FORMED, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(BlockStateProperties.HORIZONTAL_FACING);
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection().getOpposite());
        }
        @Override protected BlockState rotate(BlockState state, Rotation rotation) {
            return state.setValue(BlockStateProperties.HORIZONTAL_FACING, rotation.rotate(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
        @Override protected BlockState mirror(BlockState state, Mirror mirror) {
            return state.rotate(mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
    }

    private static final class FacingShapedModule extends FacingModule {
        private final VoxelShape shape;
        FacingShapedModule(BlockBehaviour.Properties properties, VoxelShape shape) {
            super(properties);
            this.shape = shape;
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return shape;
        }
    }

    private static final class ShapedModule extends FormableBlock {
        private final VoxelShape shape;
        ShapedModule(BlockBehaviour.Properties properties, VoxelShape shape) {
            super(properties);
            this.shape = shape;
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return shape;
        }
    }

    private static final class DataCableBlock extends Block {
        private static final Map<Direction, net.minecraft.world.level.block.state.properties.BooleanProperty> PROPS = Map.of(
            Direction.NORTH, BlockStateProperties.NORTH,
            Direction.EAST,  BlockStateProperties.EAST,
            Direction.SOUTH, BlockStateProperties.SOUTH,
            Direction.WEST,  BlockStateProperties.WEST,
            Direction.UP,    BlockStateProperties.UP,
            Direction.DOWN,  BlockStateProperties.DOWN
        );
        private static final VoxelShape HUB = Block.box(5, 5, 5, 11, 11, 11);
        private static final Map<Direction, VoxelShape> ARMS = Map.of(
            Direction.NORTH, Block.box(5, 5, 0, 11, 11, 5),
            Direction.SOUTH, Block.box(5, 5, 11, 11, 11, 16),
            Direction.WEST,  Block.box(0, 5, 5, 5, 11, 11),
            Direction.EAST,  Block.box(11, 5, 5, 16, 11, 11),
            Direction.DOWN,  Block.box(5, 0, 5, 11, 5, 11),
            Direction.UP,    Block.box(5, 11, 5, 11, 16, 11)
        );

        DataCableBlock(BlockBehaviour.Properties properties) {
            super(properties);
            BlockState base = defaultBlockState();
            for (var prop : PROPS.values()) base = base.setValue(prop, false);
            registerDefaultState(base);
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            PROPS.values().forEach(builder::add);
        }
        private boolean connectsTo(BlockState neighbor) {
            return neighbor.is(this) || neighbor.is(INTERFACE.get()) || neighbor.is(TERMINAL.get()) || neighbor.is(EXECUTION_UNIT.get());
        }
        private BlockState computeConnections(BlockState base, BlockGetter level, BlockPos pos) {
            BlockState s = base;
            for (var entry : PROPS.entrySet()) {
                s = s.setValue(entry.getValue(), connectsTo(level.getBlockState(pos.relative(entry.getKey()))));
            }
            return s;
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext ctx) {
            return computeConnections(defaultBlockState(), ctx.getLevel(), ctx.getClickedPos());
        }
        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
            if (!level.isClientSide && !old.is(this)) {
                BlockState updated = computeConnections(state, level, pos);
                if (updated != state) level.setBlock(pos, updated, 3);
            }
        }
        @Override protected BlockState updateShape(BlockState state, Direction dir, BlockState neighbor,
                                                   LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
            return state.setValue(PROPS.get(dir), connectsTo(neighbor));
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            VoxelShape shape = HUB;
            for (var entry : PROPS.entrySet()) {
                if (state.getValue(entry.getValue())) shape = Shapes.or(shape, ARMS.get(entry.getKey()));
            }
            return shape;
        }
    }

    private static final class ViewportGlass extends FormableBlock {
        ViewportGlass(BlockBehaviour.Properties properties) { super(properties); }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return GLASS_SHAPE;
        }
        @Override protected boolean skipRendering(BlockState state, BlockState adjacentState, Direction side) {
            return adjacentState.is(this) || super.skipRendering(state, adjacentState, side);
        }
        @Override protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) { return 1.0f; }
        @Override protected boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) { return true; }
    }

    private static final class CreativeTerminalItem extends Item {
        CreativeTerminalItem(Properties properties) { super(properties); }
        @Override public boolean isFoil(ItemStack stack) { return true; }
        @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (player instanceof ServerPlayer serverPlayer) {
                SurvivalAccess.openPortable(serverPlayer,stack);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        @Override public InteractionResult useOn(UseOnContext context) {
            Player player = context.getPlayer();
            if (player instanceof ServerPlayer serverPlayer) {
                SurvivalAccess.openPortable(serverPlayer,context.getItemInHand());
            }
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
        }
        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.aibotassist.creative_terminal.desc1").withStyle(ChatFormatting.AQUA));
            tooltip.add(Component.translatable("item.aibotassist.creative_terminal.desc2").withStyle(ChatFormatting.GRAY));
        }
    }

    private static final class Port extends FacingModule implements EntityBlock {
        private final boolean consoleShape;
        Port(BlockBehaviour.Properties properties, boolean consoleShape) {
            super(properties);
            this.consoleShape = consoleShape;
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new StationEntity(pos, state); }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (!consoleShape || type != ENTITY.get()) return null;
            if (level.isClientSide) {
                return (world, pos, current, entity) -> ((StationEntity) entity).clientControllerTick(world, pos, current);
            }
            return (world, pos, current, entity) -> {
                if (world instanceof net.minecraft.server.level.ServerLevel server) {
                    ((StationEntity) entity).serverControllerTick(server, current);
                }
            };
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            if (!consoleShape) return Shapes.block();
            return switch (state.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
                case SOUTH -> TERMINAL_SOUTH;
                case WEST  -> TERMINAL_WEST;
                case EAST  -> TERMINAL_EAST;
                default    -> TERMINAL_NORTH;
            };
        }

        @Override protected ItemInteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                                           Player player, InteractionHand hand, BlockHitResult hit) {
            if (held.is(CREATIVE_REMOTE.get()) && !state.is(TERMINAL.get())) {
                if (player instanceof ServerPlayer serverPlayer) SurvivalAccess.openPortable(serverPlayer,held);
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(EXECUTION_UNIT.get()) && held.is(CRAFTING_MODULE.get())) {
                if (!level.isClientSide && level.getBlockEntity(pos) instanceof StationEntity unit && unit.installCraftingModule(held.copyWithCount(1))) {
                    held.consume(1, player);
                    player.displayClientMessage(Component.translatable("aibotassist.execution_unit.expanded"), true);
                    if (player instanceof ServerPlayer sp) SurvivalAccess.sync(sp, false);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(EXECUTION_UNIT.get()) && held.is(REMOTE.get())) {
                if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof StationEntity unit) {
                    SurvivalAccess.pairExecutionUnit(serverPlayer, unit, held);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(EXCHANGE.get()) && player.isShiftKeyDown() && held.is(Items.SHEARS)) {
                if (!level.isClientSide && level.getBlockEntity(pos) instanceof StationEntity port) {
                    port.clearIncoming();
                    player.displayClientMessage(Component.translatable("aibotassist.exchange.reset_orders"),true);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(DRONE_BAY.get()) && held.is(DRONE.get())) {
                if (!level.isClientSide && level.getBlockEntity(pos) instanceof StationEntity bay) {
                    for (int slot = 0; slot < bay.getContainerSize() && !held.isEmpty(); slot++) {
                        ItemStack cur = bay.getItem(slot);
                        if (cur.isEmpty()) {
                            int take = Math.min(held.getCount(), DRONE.get().getDefaultMaxStackSize());
                            bay.setItem(slot, held.split(take));
                            bay.setChanged();
                        } else if (cur.is(DRONE.get()) && cur.getCount() < cur.getMaxStackSize()) {
                            int take = Math.min(held.getCount(), cur.getMaxStackSize() - cur.getCount());
                            cur.grow(take);
                            held.shrink(take);
                            bay.setChanged();
                        }
                    }
                    if (player instanceof ServerPlayer sp) SurvivalAccess.sync(sp, false);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(COOLANT.get()) && held.is(Items.BUCKET)) {
                if (!level.isClientSide && level.getBlockEntity(pos) instanceof StationEntity port && port.fluid(true) >= StationEntity.BUCKET) {
                    port.changeFluid(true, -StationEntity.BUCKET);
                    player.setItemInHand(hand, ItemUtils.createFilledResult(held, player, new ItemStack(HotWater.BUCKET.get())));
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(COOLANT.get()) && held.is(Items.WATER_BUCKET)) {
                if (!level.isClientSide && level.getBlockEntity(pos) instanceof StationEntity port && port.fluidRoom() >= StationEntity.BUCKET) {
                    port.changeFluid(false, StationEntity.BUCKET);
                    player.setItemInHand(hand, ItemUtils.createFilledResult(held, player, new ItemStack(Items.BUCKET)));
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(POWER.get()) && held.is(Items.REDSTONE)) {
                if (!level.isClientSide && level.getBlockEntity(pos) instanceof StationEntity port && port.room() >= 1600) {
                    port.insert(1600);
                    held.consume(1, player);
                }
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            if (state.is(TERMINAL.get()) && held.is(REMOTE.get())) {
                if (player instanceof ServerPlayer serverPlayer) SurvivalAccess.pair(serverPlayer, pos, held);
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof StationEntity station) {
                if (state.is(TERMINAL.get())) {
                    if (player.isShiftKeyDown() && SurvivalAccess.settings(serverPlayer.server).tier >= 3) {
                        StationSessions.openPanel(serverPlayer, pos);
                    } else {
                        SurvivalAccess.useOperationTerminal(serverPlayer, station);
                    }
                } else if (state.is(EXECUTION_UNIT.get())) {
                    if (player.isShiftKeyDown() && player.getMainHandItem().isEmpty() && station.hasCraftingModule()) {
                        player.getInventory().placeItemBackInInventory(station.extractCraftingModule());
                        player.displayClientMessage(Component.translatable("aibotassist.execution_unit.basic"), true);
                        SurvivalAccess.sync(serverPlayer, false);
                    } else if (SurvivalAccess.settings(serverPlayer.server).tier >= 3 && !player.isShiftKeyDown()) {
                        StationSessions.openPanel(serverPlayer, pos);
                    } else {
                        player.openMenu(station);
                    }
                } else if (state.is(EXCHANGE.get())) {
                    if (player.isShiftKeyDown()) {
                        String address=station.deliveryAddress();
                        player.displayClientMessage(Component.translatable("aibotassist.exchange.address",address)
                            .withStyle(style -> style.withClickEvent(new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.COPY_TO_CLIPBOARD,address))),false);
                    } else player.openMenu(station);
                } else if (state.is(DRONE_BAY.get())) {
                    player.openMenu(station);
                } else if (state.is(COOLANT.get())) {
                    player.displayClientMessage(Component.translatable("aibotassist.coolant.levels", station.fluid(false) / 81, station.fluid(true) / 81), true);
                } else {
                    player.displayClientMessage(Component.literal(station.stored() + " FE"), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!state.is(next.getBlock()) && level instanceof net.minecraft.server.level.ServerLevel server
                    && (state.is(TERMINAL.get()) || state.is(EXECUTION_UNIT.get()))
                    && level.getBlockEntity(pos) instanceof StationEntity controller) {
                controller.unformAll(server);
            }
            if (!state.is(next.getBlock()) && (state.is(TERMINAL.get()) || state.is(DRONE_BAY.get()) || state.is(EXCHANGE.get()) || state.is(EXECUTION_UNIT.get()))
                    && level.getBlockEntity(pos) instanceof StationEntity station) {
                Containers.dropContents(level, pos, station);
            }
            if (!state.is(next.getBlock()) && level instanceof net.minecraft.server.level.ServerLevel server) {
                if (state.is(TERMINAL.get())) StationGrid.get(server).remove(server, pos);
                else if (state.is(EXECUTION_UNIT.get())) StationGrid.get(server).removeExecutor(server, pos);
            }
            super.onRemove(state, level, pos, next, moving);
        }
    }

    private static final class DataModuleBlock extends FacingModule implements EntityBlock {
        DataModuleBlock(BlockBehaviour.Properties properties) { super(properties); }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new StationEntity(pos, state); }
        @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.LivingEntity placer, ItemStack stack) {
            if (!level.isClientSide && level instanceof net.minecraft.server.level.ServerLevel server
                    && level.getBlockEntity(pos) instanceof StationEntity entity) {
                var custom = stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
                java.util.UUID req = custom.hasUUID("AIBotDataId") ? custom.getUUID("AIBotDataId") : null;
                entity.assignDataId(server, req);
            }
        }
        @Override protected List<ItemStack> getDrops(BlockState state, net.minecraft.world.level.storage.loot.LootParams.Builder params) {
            ItemStack drop = new ItemStack(this);
            BlockEntity be = params.getOptionalParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY);
            if (be instanceof StationEntity se) {
                StationDataIds.stamp(drop, se.dataId());
            }
            return List.of(drop);
        }
        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!state.is(next.getBlock()) && level instanceof net.minecraft.server.level.ServerLevel server
                    && level.getBlockEntity(pos) instanceof StationEntity se) {
                se.releaseDataId(server);
            }
            super.onRemove(state, level, pos, next, moving);
        }
    }

    private static final class GeneratorBlock extends FacingModule implements EntityBlock {
        GeneratorBlock(BlockBehaviour.Properties properties) { super(properties); }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new StationEntity(pos, state); }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (level.isClientSide || type != ENTITY.get()) return null;
            return (world, pos, current, entity) -> ((StationEntity) entity).tickGenerator((net.minecraft.server.level.ServerLevel) world);
        }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            return UtilityDevice.open(level,pos,player);
        }
        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!state.is(next.getBlock()) && level.getBlockEntity(pos) instanceof StationEntity gen) {
                Containers.dropContents(level, pos, gen);
            }
            super.onRemove(state, level, pos, next, moving);
        }
    }
}

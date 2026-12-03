package top.goldgom.aibotassist;

import com.mojang.serialization.MapCodec;
import dev.architectury.core.block.ArchitecturyLiquidBlock;
import dev.architectury.core.fluid.ArchitecturyFlowingFluid;
import dev.architectury.core.fluid.SimpleArchitecturyFluidAttributes;
import dev.architectury.core.item.ArchitecturyBucketItem;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.cauldron.CauldronInteraction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DefaultDispenseItemBehavior;
import net.minecraft.core.dispenser.DispenseItemBehavior;
import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import top.goldgom.aibotassist.mixin.ItemAccessMixin;

public final class HotWater {
    public static final int COLOR = 0xFF80C6C2;
    private static final AtomicBoolean SETUP_DONE = new AtomicBoolean(false);
    private static final Set<Item> VANILLA_CAULDRON_RESERVED = Set.of(
        Items.BUCKET, Items.GLASS_BOTTLE, Items.POTION,
        Items.WATER_BUCKET, Items.LAVA_BUCKET, Items.POWDER_SNOW_BUCKET
    );

    private static final DeferredRegister<Fluid> FLUIDS = DeferredRegister.create("aibotassist", Registries.FLUID);
    private static final SimpleArchitecturyFluidAttributes ATTRIBUTES = SimpleArchitecturyFluidAttributes
        .ofSupplier(() -> HotWater.FLOWING, () -> HotWater.SOURCE)
        .blockSupplier(() -> HotWater.BLOCK).bucketItemSupplier(() -> HotWater.BUCKET)
        .sourceTexture(ResourceLocation.parse("minecraft:block/water_still"))
        .flowingTexture(ResourceLocation.parse("minecraft:block/water_flow"))
        .overlayTexture(ResourceLocation.parse("minecraft:block/water_overlay"))
        .fillSound(SoundEvents.BUCKET_FILL).emptySound(SoundEvents.BUCKET_EMPTY)
        .convertToSource(true).color(COLOR).temperature(353);

    public static final RegistrySupplier<ArchitecturyFlowingFluid.Source> SOURCE =
        FLUIDS.register("hot_water", () -> new ArchitecturyFlowingFluid.Source(ATTRIBUTES) {
            @Override protected boolean canConvertToSource(Level level) {
                return level.getGameRules().getBoolean(GameRules.RULE_WATER_SOURCE_CONVERSION);
            }

            // NeoForge calls this overload when evaluating adjacent sources.
            public boolean canConvertToSource(FluidState state, Level level, BlockPos pos) {
                return canConvertToSource(level);
            }

            @Override protected boolean canBeReplacedWith(FluidState state, BlockGetter level, BlockPos pos, Fluid fluid, Direction direction) {
                return direction == Direction.DOWN && !fluid.is(FluidTags.WATER);
            }

            @Override public void tick(Level level, BlockPos pos, FluidState state) {
                super.tick(level, pos, state);
                if (level instanceof ServerLevel server && level.getFluidState(pos).isSourceOfType(this)) {
                    HotWaterCooling.ensureTracked(server, pos, level.getBlockState(pos));
                }
            }

            @Override protected void spreadTo(LevelAccessor level, BlockPos pos, BlockState target, Direction direction, FluidState state) {
                super.spreadTo(level, pos, target, direction, state);
                if (state.isSource()) HotWaterCooling.onSourceRegenerated(level, pos);
            }
        });
    public static final RegistrySupplier<ArchitecturyFlowingFluid.Flowing> FLOWING =
        FLUIDS.register("flowing_hot_water", () -> new ArchitecturyFlowingFluid.Flowing(ATTRIBUTES) {
            @Override protected boolean canConvertToSource(Level level) {
                return level.getGameRules().getBoolean(GameRules.RULE_WATER_SOURCE_CONVERSION);
            }

            public boolean canConvertToSource(FluidState state, Level level, BlockPos pos) {
                return canConvertToSource(level);
            }

            @Override protected boolean canBeReplacedWith(FluidState state, BlockGetter level, BlockPos pos, Fluid fluid, Direction direction) {
                return direction == Direction.DOWN && !fluid.is(FluidTags.WATER);
            }

            @Override public void tick(Level level, BlockPos pos, FluidState state) {
                super.tick(level, pos, state);
                HotWaterCooling.onSourceRegenerated(level, pos);
            }

            @Override protected void spreadTo(LevelAccessor level, BlockPos pos, BlockState target, Direction direction, FluidState state) {
                super.spreadTo(level, pos, target, direction, state);
                if (state.isSource()) HotWaterCooling.onSourceRegenerated(level, pos);
            }
        });

    public static final RegistrySupplier<CoolingWaterBlock> BLOCK =
        StationBlocks.BLOCKS.register("hot_water", CoolingWaterBlock::new);
    public static final CauldronInteraction.InteractionMap CAULDRON_INTERACTIONS =
        CauldronInteraction.newInteractionMap("aibotassist_hot_water");
    public static final RegistrySupplier<HotWaterCauldronBlock> CAULDRON =
        StationBlocks.BLOCKS.register("hot_water_cauldron",
            () -> new HotWaterCauldronBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.CAULDRON)));

    public static final RegistrySupplier<Item> BUCKET = StationBlocks.ITEMS.register("hot_water_bucket",
        () -> new SteamingBucketItem(new Item.Properties().craftRemainder(Items.BUCKET).stacksTo(1)));
    public static final RegistrySupplier<HotWaterBottleItem> BOTTLE = StationBlocks.ITEMS.register("hot_water_bottle",
        () -> new HotWaterBottleItem(new Item.Properties().stacksTo(1)));

    public static final TagKey<Block> HEAT_SINKS =
        TagKey.create(Registries.BLOCK, ResourceLocation.parse("aibotassist:heat_sinks"));
    public static final TagKey<Block> HEAT_SOURCES =
        TagKey.create(Registries.BLOCK, ResourceLocation.parse("aibotassist:heat_sources"));
    public static final TagKey<Block> WEAK_HEAT_SOURCES =
        TagKey.create(Registries.BLOCK, ResourceLocation.parse("aibotassist:weak_heat_sources"));

    static void register() { FLUIDS.register(); }

    public static void setup() {
        if (!SETUP_DONE.compareAndSet(false, true)) return;
        registerCauldronInteractions();
        registerDispenserBehaviors();
    }

    public static boolean isHotWater(FluidState state) {
        return !state.isEmpty() && (state.is(SOURCE.get()) || state.is(FLOWING.get()));
    }

    public static boolean isHotWaterSource(FluidState state) {
        return state.isSource() && isHotWater(state);
    }

    public static ItemStack tryFillBottleFromWorld(Level level, Player player, ItemStack bottleStack,
                                                   UnaryOperator<ItemStack> turnInto) {
        BlockHitResult hit = ItemAccessMixin.aibotassist$getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY);
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos pos = hit.getBlockPos();
        if (!level.mayInteract(player, pos)) return null;
        if (!isHotWater(level.getFluidState(pos))) return null;
        level.playSound(player, player.getX(), player.getY(), player.getZ(),
            SoundEvents.BOTTLE_FILL, SoundSource.NEUTRAL, 1.0F, 1.0F);
        level.gameEvent(player, GameEvent.FLUID_PICKUP, pos);
        return turnInto.apply(new ItemStack(BOTTLE.get()));
    }

    private static void registerCauldronInteractions() {
        Map<Item, CauldronInteraction> hotMap = CAULDRON_INTERACTIONS.map();
        CauldronInteraction.WATER.map().forEach((item, interaction) -> {
            if (!VANILLA_CAULDRON_RESERVED.contains(item)) {
                hotMap.put(item, interaction);
            }
        });
        CauldronInteraction.addDefaultInteractions(hotMap);

        CauldronInteraction fillHotBucket = (state, level, pos, player, hand, stack) -> {
            if (state.is(CAULDRON.get())) {
                int oldLevel = state.getValue(LayeredCauldronBlock.LEVEL);
                if (oldLevel >= LayeredCauldronBlock.MAX_FILL_LEVEL) {
                    return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
                }
                if (level instanceof ServerLevel server) {
                    HotWaterCooling.onCauldronBucketFilled(server, pos, oldLevel);
                }
            }
            return CauldronInteraction.emptyBucket(
                level, pos, player, hand, stack,
                CAULDRON.get().defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, LayeredCauldronBlock.MAX_FILL_LEVEL),
                SoundEvents.BUCKET_EMPTY
            );
        };

        CauldronInteraction.EMPTY.map().put(BUCKET.get(), fillHotBucket);
        CauldronInteraction.WATER.map().put(BUCKET.get(), fillHotBucket);
        CauldronInteraction.LAVA.map().put(BUCKET.get(), fillHotBucket);
        CauldronInteraction.POWDER_SNOW.map().put(BUCKET.get(), fillHotBucket);
        hotMap.put(BUCKET.get(), fillHotBucket);

        hotMap.put(Items.BUCKET, (state, level, pos, player, hand, stack) -> CauldronInteraction.fillBucket(
            state, level, pos, player, hand, stack,
            new ItemStack(BUCKET.get()),
            s -> s.getValue(LayeredCauldronBlock.LEVEL) == LayeredCauldronBlock.MAX_FILL_LEVEL,
            SoundEvents.BUCKET_FILL
        ));

        hotMap.put(Items.GLASS_BOTTLE, (state, level, pos, player, hand, stack) -> {
            if (!level.isClientSide) {
                Item used = stack.getItem();
                player.setItemInHand(hand, ItemUtils.createFilledResult(stack, player, new ItemStack(BOTTLE.get())));
                player.awardStat(Stats.USE_CAULDRON);
                player.awardStat(Stats.ITEM_USED.get(used));
                LayeredCauldronBlock.lowerFillLevel(state, level, pos);
                level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1.0F, 1.0F);
                level.gameEvent(null, GameEvent.FLUID_PICKUP, pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        });

        CauldronInteraction.EMPTY.map().put(BOTTLE.get(), (state, level, pos, player, hand, stack) -> {
            if (!level.isClientSide) {
                Item used = stack.getItem();
                player.setItemInHand(hand, ItemUtils.createFilledResult(stack, player, new ItemStack(Items.GLASS_BOTTLE)));
                player.awardStat(Stats.USE_CAULDRON);
                player.awardStat(Stats.ITEM_USED.get(used));
                level.setBlockAndUpdate(pos, CAULDRON.get().defaultBlockState());
                level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1.0F, 1.0F);
                level.gameEvent(null, GameEvent.FLUID_PLACE, pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        });

        hotMap.put(BOTTLE.get(), (state, level, pos, player, hand, stack) -> {
            int oldLevel = state.getValue(LayeredCauldronBlock.LEVEL);
            if (oldLevel >= LayeredCauldronBlock.MAX_FILL_LEVEL) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            if (level instanceof ServerLevel server) {
                Item used = stack.getItem();
                player.setItemInHand(hand, ItemUtils.createFilledResult(stack, player, new ItemStack(Items.GLASS_BOTTLE)));
                player.awardStat(Stats.USE_CAULDRON);
                player.awardStat(Stats.ITEM_USED.get(used));
                HotWaterCooling.onCauldronBottleAdded(server, pos, oldLevel);
                level.setBlockAndUpdate(pos, state.cycle(LayeredCauldronBlock.LEVEL));
                level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1.0F, 1.0F);
                level.gameEvent(null, GameEvent.FLUID_PLACE, pos);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        });
    }

    private static void registerDispenserBehaviors() {
        DispenseItemBehavior waterBucketDispense = DispenserBlock.DISPENSER_REGISTRY.get(Items.WATER_BUCKET);
        if (waterBucketDispense != null) {
            DispenserBlock.registerBehavior(BUCKET.get(), waterBucketDispense);
        }

        DispenseItemBehavior prevGlassBottle = DispenserBlock.DISPENSER_REGISTRY.get(Items.GLASS_BOTTLE);
        OptionalDispenseItemBehavior hotBottleFiller = new OptionalDispenseItemBehavior() {
            @Override protected ItemStack execute(BlockSource source, ItemStack stack) {
                ServerLevel level = source.level();
                BlockPos target = source.pos().relative(source.state().getValue(DispenserBlock.FACING));
                if (isHotWater(level.getFluidState(target))) {
                    setSuccess(true);
                    level.gameEvent(null, GameEvent.FLUID_PICKUP, source.pos());
                    return consumeWithRemainder(source, stack, new ItemStack(BOTTLE.get()));
                }
                setSuccess(false);
                return stack;
            }
        };
        DispenserBlock.registerBehavior(Items.GLASS_BOTTLE, (source, stack) -> {
            ServerLevel level = source.level();
            BlockPos target = source.pos().relative(source.state().getValue(DispenserBlock.FACING));
            if (isHotWater(level.getFluidState(target))) {
                return hotBottleFiller.dispense(source, stack);
            }
            return prevGlassBottle != null
                ? prevGlassBottle.dispense(source, stack)
                : new DefaultDispenseItemBehavior().dispense(source, stack);
        });

        DispenserBlock.registerBehavior(BOTTLE.get(), new DefaultDispenseItemBehavior() {
            private final DefaultDispenseItemBehavior fallback = new DefaultDispenseItemBehavior();

            @Override protected ItemStack execute(BlockSource source, ItemStack stack) {
                ServerLevel level = source.level();
                BlockPos pos = source.pos();
                BlockPos target = pos.relative(source.state().getValue(DispenserBlock.FACING));
                if (level.getBlockState(target).is(BlockTags.CONVERTABLE_TO_MUD)) {
                    for (int i = 0; i < 5; i++) {
                        level.sendParticles(
                            ParticleTypes.SPLASH,
                            pos.getX() + level.random.nextDouble(),
                            pos.getY() + 1.0,
                            pos.getZ() + level.random.nextDouble(),
                            1, 0.0, 0.0, 0.0, 1.0
                        );
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1.0F, 1.0F);
                    level.gameEvent(null, GameEvent.FLUID_PLACE, pos);
                    level.setBlockAndUpdate(target, Blocks.MUD.defaultBlockState());
                    return consumeWithRemainder(source, stack, new ItemStack(Items.GLASS_BOTTLE));
                }
                return fallback.dispense(source, stack);
            }
        });
    }

    private HotWater() {}

    static void spawnHandSteam(Level level, Entity entity, ItemStack stack, boolean isSelected) {
        if (!level.isClientSide || !(entity instanceof Player player)) return;
        boolean inMain = isSelected && player.getMainHandItem() == stack;
        boolean inOff = player.getOffhandItem() == stack;
        if (!inMain && !inOff) return;
        RandomSource random = level.getRandom();
        if (random.nextInt(9) != 0) return;
        boolean rightSide = (player.getMainArm() == HumanoidArm.RIGHT) == inMain;
        float yawRad = player.getYRot() * ((float) Math.PI / 180f);
        Vec3 forward = new Vec3(-Math.sin(yawRad), 0, Math.cos(yawRad));
        Vec3 side = new Vec3(Math.cos(yawRad), 0, Math.sin(yawRad)).scale(rightSide ? -0.32 : 0.32);
        double px = player.getX() + forward.x * 0.42 + side.x + (random.nextDouble() - 0.5) * 0.08;
        double py = player.getEyeY() - 0.36 + random.nextDouble() * 0.06;
        double pz = player.getZ() + forward.z * 0.42 + side.z + (random.nextDouble() - 0.5) * 0.08;
        level.addParticle(ParticleTypes.WHITE_SMOKE, px, py, pz,
            (random.nextDouble() - 0.5) * 0.006, 0.022 + random.nextDouble() * 0.012, (random.nextDouble() - 0.5) * 0.006);
    }

    public static final class SteamingBucketItem extends ArchitecturyBucketItem {
        SteamingBucketItem(Item.Properties properties) { super(SOURCE, properties); }

        @Override public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
            super.inventoryTick(stack, level, entity, slotId, isSelected);
            spawnHandSteam(level, entity, stack, isSelected);
        }
    }

    public static final class HotWaterBottleItem extends Item {
        private static final int DRINK_DURATION = 32;

        HotWaterBottleItem(Item.Properties properties) { super(properties); }

        @Override public int getUseDuration(ItemStack stack, LivingEntity entity) {
            return DRINK_DURATION;
        }

        @Override public UseAnim getUseAnimation(ItemStack stack) {
            return UseAnim.DRINK;
        }

        @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            return ItemUtils.startUsingInstantly(level, player, hand);
        }

        @Override public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
            Player player = entity instanceof Player p ? p : null;
            if (player instanceof ServerPlayer serverPlayer) {
                CriteriaTriggers.CONSUME_ITEM.trigger(serverPlayer, stack);
            }
            if (!level.isClientSide) {
                entity.hurt(level.damageSources().hotFloor(), 1.0F);
                level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                    SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.35F, 1.8F);
                if (level instanceof ServerLevel server) {
                    server.sendParticles(ParticleTypes.CLOUD,
                        entity.getX(), entity.getEyeY(), entity.getZ(),
                        6, 0.18, 0.12, 0.18, 0.02);
                }
            }
            if (player != null) {
                player.awardStat(Stats.ITEM_USED.get(this));
                stack.consume(1, player);
            }
            if (player == null || !player.hasInfiniteMaterials()) {
                if (stack.isEmpty()) {
                    return new ItemStack(Items.GLASS_BOTTLE);
                }
                if (player != null) {
                    ItemStack bottle = new ItemStack(Items.GLASS_BOTTLE);
                    if (!player.getInventory().add(bottle)) {
                        player.drop(bottle, false);
                    }
                }
            }
            return stack;
        }

        @Override public InteractionResult useOn(UseOnContext context) {
            Level level = context.getLevel();
            BlockPos pos = context.getClickedPos();
            Player player = context.getPlayer();
            ItemStack stack = context.getItemInHand();
            if (context.getClickedFace() != Direction.DOWN && level.getBlockState(pos).is(BlockTags.CONVERTABLE_TO_MUD)) {
                level.playSound(null, pos, SoundEvents.GENERIC_SPLASH, SoundSource.BLOCKS, 1.0F, 1.0F);
                if (player != null) {
                    player.setItemInHand(context.getHand(),
                        ItemUtils.createFilledResult(stack, player, new ItemStack(Items.GLASS_BOTTLE)));
                    player.awardStat(Stats.ITEM_USED.get(stack.getItem()));
                }
                if (!level.isClientSide) {
                    ServerLevel server = (ServerLevel) level;
                    for (int i = 0; i < 5; i++) {
                        server.sendParticles(
                            ParticleTypes.SPLASH,
                            pos.getX() + level.random.nextDouble(),
                            pos.getY() + 1.0,
                            pos.getZ() + level.random.nextDouble(),
                            1, 0.0, 0.0, 0.0, 1.0
                        );
                    }
                }
                level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1.0F, 1.0F);
                level.gameEvent(null, GameEvent.FLUID_PLACE, pos);
                level.setBlockAndUpdate(pos, Blocks.MUD.defaultBlockState());
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            return InteractionResult.PASS;
        }

        @Override public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
            super.inventoryTick(stack, level, entity, slotId, isSelected);
            spawnHandSteam(level, entity, stack, isSelected);
        }

        @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.aibotassist.hot_water_bottle.desc").withStyle(ChatFormatting.GOLD));
        }
    }

    public static final class HotWaterCauldronBlock extends LayeredCauldronBlock {
        public static final MapCodec<LayeredCauldronBlock> CODEC =
            simpleCodec(props -> (LayeredCauldronBlock) new HotWaterCauldronBlock(props));

        public HotWaterCauldronBlock(Properties properties) {
            super(Biome.Precipitation.NONE, CAULDRON_INTERACTIONS, properties);
        }

        @Override public MapCodec<LayeredCauldronBlock> codec() {
            return CODEC;
        }

        @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
            return new ItemStack(Items.CAULDRON);
        }

        @Override protected boolean canReceiveStalactiteDrip(Fluid fluid) {
            return false;
        }

        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
            super.onPlace(state, level, pos, old, moving);
            if (level instanceof ServerLevel server && !old.is(this)) {
                HotWaterCooling.onCauldronPlaced(server, pos);
            }
        }

        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (level instanceof ServerLevel server && !state.is(next.getBlock())) {
                HotWaterCooling.onCauldronRemoved(server, pos);
            }
            super.onRemove(state, level, pos, next, moving);
        }

        @Override public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
            super.animateTick(state, level, pos, random);
            BlockPos above = pos.above();
            if (level.getBlockState(above).isSolidRender(level, above)) return;
            double surfaceY = pos.getY() + getContentHeight(state) + 0.02;
            if (random.nextInt(3) == 0) {
                double x = pos.getX() + 0.25 + random.nextDouble() * 0.5;
                double z = pos.getZ() + 0.25 + random.nextDouble() * 0.5;
                level.addParticle(ParticleTypes.WHITE_SMOKE, x, surfaceY, z,
                    (random.nextDouble() - 0.5) * 0.006, 0.022 + random.nextDouble() * 0.015, (random.nextDouble() - 0.5) * 0.006);
            }
            if (random.nextInt(6) == 0) {
                level.addParticle(ParticleTypes.BUBBLE_POP,
                    pos.getX() + 0.25 + random.nextDouble() * 0.5,
                    surfaceY,
                    pos.getZ() + 0.25 + random.nextDouble() * 0.5,
                    0.0, 0.01, 0.0);
            }
        }
    }

    public static final class CoolingWaterBlock extends ArchitecturyLiquidBlock {
        public static final IntegerProperty COOLING_AGE = IntegerProperty.create("cooling_age", 0, 3);

        CoolingWaterBlock() { super(SOURCE, BlockBehaviour.Properties.ofFullCopy(Blocks.WATER)); }

        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
            super.onPlace(state, level, pos, old, moving);
            if (level instanceof ServerLevel server && state.getFluidState().isSource()) {
                if (!old.is(this) || !old.getFluidState().isSource()) {
                    HotWaterCooling.onFluidPlaced(server, pos);
                }
            }
        }

        @Override protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (level instanceof ServerLevel server && !state.is(next.getBlock())) {
                HotWaterCooling.onFluidRemoved(server, pos);
            }
            super.onRemove(state, level, pos, next, moving);
        }

        @Override public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
            super.animateTick(state, level, pos, random);
            BlockPos above = pos.above();
            if (!level.getFluidState(above).isEmpty() || level.getBlockState(above).isSolidRender(level, above)) return;
            int age = state.getValue(COOLING_AGE);
            // Freshly heated water steams more actively and tapers off as it cools toward ambient temperature.
            if (random.nextInt(age + 2) == 0) {
                double x = pos.getX() + 0.15 + random.nextDouble() * 0.7;
                double y = pos.getY() + 0.9;
                double z = pos.getZ() + 0.15 + random.nextDouble() * 0.7;
                level.addParticle(ParticleTypes.WHITE_SMOKE, x, y, z,
                    (random.nextDouble() - 0.5) * 0.008, 0.025 + random.nextDouble() * 0.018, (random.nextDouble() - 0.5) * 0.008);
            }
            if (age <= 1 && random.nextInt(7) == 0) {
                double x = pos.getX() + 0.2 + random.nextDouble() * 0.6;
                double z = pos.getZ() + 0.2 + random.nextDouble() * 0.6;
                level.addParticle(ParticleTypes.CLOUD, x, pos.getY() + 0.92, z,
                    0.0, 0.03 + random.nextDouble() * 0.015, 0.0);
            }
            if (random.nextInt(5) == 0) {
                level.addParticle(ParticleTypes.BUBBLE_POP,
                    pos.getX() + 0.15 + random.nextDouble() * 0.7,
                    pos.getY() + 0.86,
                    pos.getZ() + 0.15 + random.nextDouble() * 0.7,
                    0.0, 0.01, 0.0);
            }
        }

        @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (state.getFluidState().isSource()) {
                HotWaterCooling.ensureTracked(level, pos, state);
            }
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(COOLING_AGE);
        }
    }
}

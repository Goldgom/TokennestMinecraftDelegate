package top.goldgom.aibotassist.test;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import top.goldgom.aibotassist.HotWater;
import top.goldgom.aibotassist.HotWaterCooling;
import top.goldgom.aibotassist.HotWaterScalding;
import top.goldgom.aibotassist.mixin.ItemAccessMixin;

public final class HotWaterScenario {
    private HotWaterScenario() {}

    public static void cauldronBottleDispenserAndAdvancement(GameTestHelper test) {
        var level = test.getLevel();
        var server = level.getServer();
        var profile = new GameProfile(UUID.randomUUID(), "hot-water-tester");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        player.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), player, cookie) {
            @Override public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        player.setGameMode(GameType.SURVIVAL);
        try {
            var cauldronRel = new BlockPos(1, 2, 1);
            var cauldronAbs = test.absolutePos(cauldronRel);
            test.setBlock(cauldronRel.below(), Blocks.STONE);
            test.setBlock(cauldronRel, Blocks.CAULDRON);
            player.moveTo(cauldronAbs.getX() + 0.5, cauldronAbs.getY(), cauldronAbs.getZ() + 2.0, 180f, 0f);

            // 1) Hot water bucket -> empty cauldron becomes level-3 hot water cauldron
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(HotWater.BUCKET.get()));
            var hitCauldron = new BlockHitResult(Vec3.atCenterOf(cauldronAbs), Direction.UP, cauldronAbs, false);
            player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hitCauldron);
            test.assertTrue(test.getBlockState(cauldronRel).is(HotWater.CAULDRON.get())
                && test.getBlockState(cauldronRel).getValue(LayeredCauldronBlock.LEVEL) == 3
                && player.getMainHandItem().is(Items.BUCKET),
                "Hot water bucket did not fill cauldron to level 3");

            // 2) Glass bottle takes 3 hot water bottles out of cauldron until empty
            for (int expectedLevel = 2; expectedLevel >= 0; expectedLevel--) {
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
                player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hitCauldron);
                test.assertTrue(player.getMainHandItem().is(HotWater.BOTTLE.get()),
                    "Glass bottle did not extract hot water bottle from cauldron");
                if (expectedLevel > 0) {
                    test.assertTrue(test.getBlockState(cauldronRel).is(HotWater.CAULDRON.get())
                        && test.getBlockState(cauldronRel).getValue(LayeredCauldronBlock.LEVEL) == expectedLevel,
                        "Cauldron level did not decrement to " + expectedLevel);
                } else {
                    test.assertTrue(test.getBlockState(cauldronRel).is(Blocks.CAULDRON),
                        "Emptied hot water cauldron did not revert to empty cauldron");
                }
            }

            // 3) Pour hot water bottles back into cauldron (0 -> 1 -> 2 -> 3), then scoop with bucket
            for (int expectedLevel = 1; expectedLevel <= 3; expectedLevel++) {
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(HotWater.BOTTLE.get()));
                player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hitCauldron);
                test.assertTrue(player.getMainHandItem().is(Items.GLASS_BOTTLE)
                    && test.getBlockState(cauldronRel).is(HotWater.CAULDRON.get())
                    && test.getBlockState(cauldronRel).getValue(LayeredCauldronBlock.LEVEL) == expectedLevel,
                    "Hot water bottle did not fill cauldron to level " + expectedLevel);
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hitCauldron);
            test.assertTrue(test.getBlockState(cauldronRel).is(Blocks.CAULDRON)
                && player.getMainHandItem().is(HotWater.BUCKET.get()),
                "Empty bucket did not collect full hot water cauldron");

            // 4) Glass bottle directly on world hot water source block -> hot water bottle
            var poolRel = new BlockPos(1, 8, 1);
            var poolAbs = test.absolutePos(poolRel);
            buildBasin(test, poolRel);
            test.setBlock(poolRel, HotWater.BLOCK.get());
            test.setBlock(poolRel.above(), Blocks.AIR);
            test.setBlock(poolRel.above(2), Blocks.AIR);
            player.moveTo(poolAbs.getX() + 0.5, poolAbs.getY() + 1.0, poolAbs.getZ() + 0.5);
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(poolAbs));
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
            var pickupHit = ItemAccessMixin.aibotassist$getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY);
            test.assertTrue(pickupHit.getType() == HitResult.Type.BLOCK && pickupHit.getBlockPos().equals(poolAbs),
                "Bottle ray missed its hot water source: " + pickupHit.getType() + " at " + pickupHit.getBlockPos()
                    + ", expected " + poolAbs + ", source=" + level.getFluidState(poolAbs));
            var pickup = player.gameMode.useItem(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND);
            test.assertTrue(player.getMainHandItem().is(HotWater.BOTTLE.get()),
                "Glass bottle did not collect hot water: " + pickup + ", " + player.getMainHandItem());

            // 5) Dispenser with glass bottle facing hot water fills hot water bottle
            var dispenserRel = poolRel.above();
            test.setBlock(dispenserRel, Blocks.DISPENSER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.DOWN));
            var dispenser = (DispenserBlockEntity) test.getBlockEntity(dispenserRel);
            dispenser.setItem(0, new ItemStack(Items.GLASS_BOTTLE));
            test.setBlock(dispenserRel.above(), Blocks.REDSTONE_BLOCK);
            test.runAtTickTime(8, () -> {
                try {
                    test.assertTrue(dispenser.getItem(0).is(HotWater.BOTTLE.get()),
                        "Dispenser glass bottle did not collect hot water bottle: " + dispenser.getItem(0));

                    // 6) Drinking returns a glass bottle and unlocks the hidden advancement.
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(HotWater.BOTTLE.get()));
                    ItemStack afterDrink = player.getMainHandItem().finishUsingItem(level, player);
                    test.assertTrue(afterDrink.is(Items.GLASS_BOTTLE), "Drinking hot water did not return glass bottle");
                    var adv = server.getAdvancements().get(ResourceLocation.parse("aibotassist:drink_hot_water"));
                    test.assertTrue(adv != null && player.getAdvancements().getOrStartProgress(adv).isDone(),
                        "Drinking hot water did not grant advancement aibotassist:drink_hot_water");
                } finally {
                    for (int dy = 0; dy <= 11; dy++) {
                        for (int dx = 0; dx <= 2; dx++) {
                            for (int dz = 0; dz <= 2; dz++) {
                                test.setBlock(new BlockPos(dx, dy, dz), Blocks.AIR);
                            }
                        }
                    }
                    player.getAdvancements().stopListening();
                }
                test.succeed();
            });
        } catch (Throwable err) {
            player.getAdvancements().stopListening();
            throw err;
        }
    }

    public static void connectedCoolingAndHeatSources(GameTestHelper test) {
        var level = test.getLevel();

        // Setup A (y=6): Isolated 1-block control pool (cools naturally in ~400 ticks / 20s)
        var ctrlPos = new BlockPos(1, 6, 1);
        buildBasin(test, ctrlPos);
        test.setBlock(ctrlPos, HotWater.BLOCK.get());

        // Three connected sources with blue ice under one cell cool together in about 345 ticks.
        var sharedA = new BlockPos(1, 12, 1);
        var sharedB = new BlockPos(2, 12, 1);
        var sharedC = new BlockPos(3, 12, 1);
        buildBasin(test, sharedA, sharedB, sharedC);
        test.setBlock(sharedA.below(), Blocks.BLUE_ICE);
        test.setBlock(sharedA, HotWater.BLOCK.get());
        test.setBlock(sharedB, HotWater.BLOCK.get());
        test.setBlock(sharedC, HotWater.BLOCK.get());

        // Setup C (y=18): Merging aged pool M1 (placed at t=0) with fresh M2 (placed at t=300)
        var merge1 = new BlockPos(1, 18, 1);
        var merge2 = new BlockPos(2, 18, 1);
        buildBasin(test, merge1, merge2);
        test.setBlock(merge1, HotWater.BLOCK.get());

        // Setup D1 (y=24): Paused pool over Magma Block (Manhattan dist 1)
        var pausedPool = new BlockPos(1, 24, 1);
        buildBasin(test, pausedPool);
        test.setBlock(pausedPool.below(), Blocks.MAGMA_BLOCK);
        test.setBlock(pausedPool, HotWater.BLOCK.get());

        // A magma block three blocks below still slows the pool.
        var slowedPool = new BlockPos(1, 30, 1);
        buildBasin(test, slowedPool);
        test.setBlock(slowedPool.below(3), Blocks.MAGMA_BLOCK);
        test.setBlock(slowedPool, HotWater.BLOCK.get());

        // Setup E1 (y=36): Control cauldron
        var ctrlCauldron = new BlockPos(1, 36, 1);
        test.setBlock(ctrlCauldron.below(), Blocks.STONE);
        test.setBlock(ctrlCauldron, HotWater.CAULDRON.get().defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 2));

        // Setup E2 (y=42): Cauldron over lit campfire
        var heatedCauldron = new BlockPos(1, 42, 1);
        test.setBlock(heatedCauldron.below(), Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true));
        test.setBlock(heatedCauldron, HotWater.CAULDRON.get().defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 2));

        var largePool = new BlockPos(1, 48, 1);
        buildBasin(test, largePool, largePool.east());
        test.setBlock(largePool, HotWater.BLOCK.get());
        test.setBlock(largePool.east(), HotWater.BLOCK.get());

        // At t=125: An isolated Blue Ice block would already be cold (100 ticks),
        // but sharedA/B/C share their heat and must still be hot.
        test.runAtTickTime(125, () -> {
            test.assertTrue(test.getBlockState(sharedA).is(HotWater.BLOCK.get())
                && test.getBlockState(sharedB).is(HotWater.BLOCK.get())
                && test.getBlockState(sharedC).is(HotWater.BLOCK.get()),
                "Blue ice block cooled independently instead of sharing timer with connected pool");
            int ageA = test.getBlockState(sharedA).getValue(HotWater.CoolingWaterBlock.COOLING_AGE);
            int ageB = test.getBlockState(sharedB).getValue(HotWater.CoolingWaterBlock.COOLING_AGE);
            int ageC = test.getBlockState(sharedC).getValue(HotWater.CoolingWaterBlock.COOLING_AGE);
            test.assertTrue(ageA == ageB && ageB == ageC,
                "Connected hot water blocks diverged in cooling_age: " + ageA + "," + ageB + "," + ageC);
        });

        test.runAtTickTime(365, () -> {
            test.assertTrue(test.getBlockState(sharedA).is(Blocks.WATER)
                && test.getBlockState(sharedB).is(Blocks.WATER)
                && test.getBlockState(sharedC).is(Blocks.WATER),
                "Connected hot water pool did not cool together to water");
        });

        // At t=300: add fresh hot water block merge2 adjacent to aged merge1 (~3600 progress)
        test.runAtTickTime(300, () -> {
            test.setBlock(merge2, HotWater.BLOCK.get());
        });

        // At t=425: control pool & control cauldron have finished their 400-tick cooling!
        test.runAtTickTime(425, () -> {
            test.assertTrue(test.getBlockState(ctrlPos).is(Blocks.WATER),
                "Control hot water did not cool within 20 seconds");
            int largeProgress = HotWaterCooling.getSourceProgress(level, test.absolutePos(largePool));
            test.assertTrue(largeProgress > 0 && largeProgress < HotWaterCooling.MAX_PROGRESS
                && largeProgress == HotWaterCooling.getSourceProgress(level, test.absolutePos(largePool.east())),
                "A larger pool should cool more slowly and share its progress");
            test.assertTrue(test.getBlockState(ctrlCauldron).is(Blocks.WATER_CAULDRON)
                && test.getBlockState(ctrlCauldron).getValue(LayeredCauldronBlock.LEVEL) == 2,
                "Control hot water cauldron did not cool to water cauldron level 2");

            test.assertTrue(test.getBlockState(merge1).is(HotWater.BLOCK.get())
                && test.getBlockState(merge2).is(HotWater.BLOCK.get()),
                "Aged block cooled separately instead of sharing timer with newly connected hot water");
            int pM1 = HotWaterCooling.getSourceProgress(level, test.absolutePos(merge1));
            int pM2 = HotWaterCooling.getSourceProgress(level, test.absolutePos(merge2));
            test.assertTrue(pM1 > 0 && pM1 == pM2,
                "Merged hot water blocks do not share identical progress: " + pM1 + " vs " + pM2);

            test.assertTrue(test.getBlockState(pausedPool).is(HotWater.BLOCK.get())
                && HotWaterCooling.getSourceProgress(level, test.absolutePos(pausedPool)) == 0,
                "Adjacent magma block did not pause hot water cooling");
            test.assertTrue(test.getBlockState(heatedCauldron).is(HotWater.CAULDRON.get())
                && HotWaterCooling.getCauldronProgress(level, test.absolutePos(heatedCauldron)) == 0,
                "Lit campfire under cauldron did not pause cauldron cooling");

            int slowProg = HotWaterCooling.getSourceProgress(level, test.absolutePos(slowedPool));
            test.assertTrue(test.getBlockState(slowedPool).is(HotWater.BLOCK.get())
                && slowProg > 0 && slowProg < HotWaterCooling.MAX_PROGRESS,
                "Nearby magma block at distance 3 did not slow cooling (progress=" + slowProg + ")");

            // Extinguish campfire and put blue ice next to cauldron so it resumes and cools within 100 ticks
            test.setBlock(heatedCauldron.below(), Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false));
            test.setBlock(heatedCauldron.east(), Blocks.BLUE_ICE);
        });

        test.runAtTickTime(545, () -> {
            try {
                test.assertTrue(test.getBlockState(heatedCauldron).is(Blocks.WATER_CAULDRON)
                    && test.getBlockState(heatedCauldron).getValue(LayeredCauldronBlock.LEVEL) == 2,
                    "Extinguished campfire cauldron did not resume and finish cooling");
            } finally {
                for (int y = 4; y <= 50; y++) {
                    for (int x = 0; x <= 4; x++) {
                        for (int z = 0; z <= 2; z++) {
                            test.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                        }
                    }
                }
            }
            test.succeed();
        });
    }

    public static void flowingWaterAndScalding(GameTestHelper test) {
        var source = new BlockPos(1, 5, 1);
        var flow = source.east();
        var cold = source.above(5);
        buildBasin(test, source, flow);
        var coldFlow = cold.east();
        buildBasin(test, cold, coldFlow);
        test.setBlock(flow, Blocks.AIR);
        test.setBlock(coldFlow, Blocks.AIR);
        test.setBlock(source, HotWater.BLOCK.get());
        test.setBlock(cold, Blocks.WATER);

        test.runAtTickTime(25, () -> {
            var state = test.getBlockState(flow).getFluidState();
            test.assertTrue(test.getBlockState(coldFlow).is(Blocks.WATER), "Vanilla water did not flow into its channel");
            test.assertTrue(HotWater.isHotWater(state) && !state.isSource(),
                "Hot water did not flow into its channel: " + test.getBlockState(source) + " -> " + test.getBlockState(flow));

            var pig = test.spawn(EntityType.PIG, flow);
            pig.setNoAi(true);
            pig.setNoGravity(true);
            var control = test.spawn(EntityType.PIG, cold);
            control.setNoAi(true);
            control.setNoGravity(true);
            float originalHealth = pig.getHealth();

            test.runAtTickTime(80, () -> {
                test.assertTrue(pig.isInWater(), "Flowing hot water was not recognized as water");
                test.assertTrue(!pig.hasEffect(HotWaterScalding.SCALDING) && pig.getHealth() == originalHealth,
                    "Brief hot water exposure scalded the pig");
            });

            test.runAtTickTime(160, () -> {
                test.assertTrue(pig.hasEffect(HotWaterScalding.SCALDING)
                    && pig.getHealth() <= originalHealth - 1 && pig.getHealth() >= originalHealth - 2,
                    "Prolonged exposure should apply Scalding and deal gradual damage");
                test.assertTrue(!control.hasEffect(HotWaterScalding.SCALDING) && control.getHealth() == originalHealth,
                    "Cold water also scalded the pig");
                var dry = test.absolutePos(source.above(2));
                pig.teleportTo(dry.getX() + 0.5, dry.getY(), dry.getZ() + 0.5);
            });

            test.runAtTickTime(250, () -> {
                test.assertTrue(!pig.hasEffect(HotWaterScalding.SCALDING),
                    "Scalding should expire after leaving hot water");
                pig.discard();
                control.discard();
                for (BlockPos cell : java.util.List.of(source, flow, cold, coldFlow)) {
                    test.setBlock(cell, Blocks.AIR);
                    test.setBlock(cell.below(), Blocks.AIR);
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        test.setBlock(cell.relative(side), Blocks.AIR);
                    }
                }
                test.succeed();
            });
        });
    }

    public static void vanillaWaterInteractions(GameTestHelper test) {
        var level = test.getLevel();
        var lavaAbove = new BlockPos(1, 6, 1);
        var lavaSource = lavaAbove.above(6);
        var lavaFlow = lavaSource.above(6);
        var middle = lavaFlow.above(6);

        buildBasin(test, lavaAbove);
        buildBasin(test, lavaAbove.above(), lavaAbove.above().east());
        // Leave the hot water as the floor directly below the falling lava.
        test.setBlock(lavaAbove, HotWater.BLOCK.get());
        test.setBlock(lavaAbove.above().east(), Blocks.STONE);
        test.setBlock(lavaAbove.above(), Blocks.LAVA);

        for (BlockPos lava : java.util.List.of(lavaSource, lavaFlow)) {
            buildBasin(test, lava, lava.east());
            test.setBlock(lava.east(), Blocks.AIR);
            test.setBlock(lava, Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, lava.equals(lavaSource) ? 0 : 1));
            test.setBlock(lava.east(), HotWater.BLOCK.get());
        }

        buildBasin(test, middle.west(), middle, middle.east());
        test.setBlock(middle.east(), HotWater.BLOCK.get());
        test.setBlock(middle.west(), HotWater.BLOCK.get());
        test.setBlock(middle, Blocks.STONE);

        test.runAtTickTime(50, () -> {
            test.assertTrue(test.getBlockState(lavaAbove).is(Blocks.STONE), "Lava flowing down onto hot water should form stone");
            test.assertTrue(test.getBlockState(lavaSource).is(Blocks.OBSIDIAN), "Lava source beside hot water should form obsidian");
            test.assertTrue(test.getBlockState(lavaFlow).is(Blocks.COBBLESTONE), "Flowing lava beside hot water should form cobblestone");

            var rules = level.getGameRules().getRule(GameRules.RULE_WATER_SOURCE_CONVERSION);
            var middlePos = test.absolutePos(middle);
            var westPos = test.absolutePos(middle.west());
            var westFluid = level.getFluidState(westPos);
            boolean previous = rules.get();
            try {
                rules.set(false, level.getServer());
                test.setBlock(middle, Blocks.AIR);
                westFluid.tick(level, westPos);
                var flowing = level.getFluidState(middlePos);
                test.assertTrue(HotWater.isHotWater(flowing) && !flowing.isSource(),
                    "Hot water should respect waterSourceConversion=false");

                rules.set(true, level.getServer());
                flowing.tick(level, middlePos);
                test.assertTrue(HotWater.isHotWaterSource(level.getFluidState(middlePos)),
                    "Two hot water sources should regenerate the middle source");
                int progress = HotWaterCooling.getSourceProgress(level, middlePos);
                test.assertTrue(progress > 0 && progress == HotWaterCooling.getSourceProgress(level, westPos),
                    "Regenerated hot water source should inherit the pool's cooling progress");
            } finally {
                rules.set(previous, level.getServer());
            }
            test.succeed();
        });
    }

    private static void buildBasin(GameTestHelper test, BlockPos... cells) {
        var cellSet = java.util.Set.of(cells);
        for (BlockPos cell : cells) {
            test.setBlock(cell.below(), Blocks.STONE);
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos wall = cell.relative(side);
                if (!cellSet.contains(wall)) {
                    test.setBlock(wall, Blocks.STONE);
                }
            }
        }
    }
}

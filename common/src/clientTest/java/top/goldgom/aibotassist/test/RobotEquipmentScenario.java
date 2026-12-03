package top.goldgom.aibotassist.test;

import top.goldgom.aibotassist.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

public final class RobotEquipmentScenario {
    public static void run(GameTestHelper test, java.util.function.Consumer<net.minecraft.network.Connection> configureConnection) {
        var level = test.getLevel();
        var front = Direction.NORTH;
        var srvPos = test.absolutePos(new BlockPos(2, 2, 2));
        var execPos = srvPos.above(8);
        StationEntity.placeStructure(level, srvPos, front, 1, true);
        ((StationEntity) level.getBlockEntity(StationEntity.powerPos(srvPos, front))).insert(16000);
        ((StationEntity) level.getBlockEntity(StationEntity.coolantPos(srvPos, front))).changeFluid(false, 4 * StationEntity.BUCKET);
        var srv = (StationEntity) level.getBlockEntity(srvPos);

        var profile = new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "exec-admin");
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(profile, false);
        var player = new net.minecraft.server.level.ServerPlayer(level.getServer(), level, profile, cookie.clientInformation()) {
            @Override public boolean hasPermissions(int permLevel) { return true; }
        };
        var conn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var ch = new io.netty.channel.embedded.EmbeddedChannel(conn);
        configureConnection.accept(conn);
        level.getServer().getPlayerList().placeNewPlayer(conn, player, cookie);
        var commands = level.getServer().getCommands();
        var console = level.getServer().createCommandSourceStack();
        Runnable cleanup = () -> {
            FakePlayerService.remove(player.getUUID());
            commands.performPrefixedCommand(console, "aibot survival tier 1");
            player.server.getPlayerList().remove(player);
            ch.finishAndReleaseAll();
        };

        try {
            player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            player.moveTo(srvPos.getX() + 0.5, srvPos.getY(), srvPos.getZ() - 1.5, 0, 0);
            commands.performPrefixedCommand(console, "aibot survival tier 3");
            var remote = new ItemStack(StationBlocks.REMOTE.get());
            remote.set(net.minecraft.core.component.DataComponents.LODESTONE_TRACKER,
                new net.minecraft.world.item.component.LodestoneTracker(java.util.Optional.of(
                    net.minecraft.core.GlobalPos.of(level.dimension(),srvPos)),false));
            player.getInventory().setItem(1,remote);

            // Without Execution Unit, spawning robot FakePlayer in Mode 3 must be rejected
            var spawnArgs = new com.google.gson.JsonObject();
            spawnArgs.addProperty("action", "spawn");
            var deniedSpawn = FakePlayerService.handle(player, "fakeplayer_control", spawnArgs);
            test.assertTrue("rejected".equals(deniedSpawn.get("status").getAsString()), "Spawn without Execution Unit should fail in Mode 3");

            // Build wireless-linked AI Execution Unit
            StationEntity.placeExecutionUnit(level, execPos, front, true);
            ((StationEntity) level.getBlockEntity(StationEntity.executorPowerPos(execPos, front))).insert(16000);
            var exec = (StationEntity) level.getBlockEntity(execPos);
            exec.executorDroneBays().getFirst().setItem(0, new ItemStack(StationBlocks.DRONE.get(), 4));

            var spawned = FakePlayerService.handle(player, "fakeplayer_control", spawnArgs);
            test.assertTrue(!"rejected".equals(spawned.get("status").getAsString()), "Robot spawn via Execution Unit failed: " + spawned);
            var fake = FakePlayerService.activeActor(player.getUUID());
            test.assertTrue(fake != null && FakePlayerService.isRobotProfile(fake.getGameProfile()), "Spawned actor lacks cyber robot profile");
            var pad = exec.androidSpawnPos();

            // Command teleport 6 blocks north — must animate smoothly over ticks instead of instant blinking!
            double targetX = pad.getX() + 0.5, targetY = pad.getY() + 1.0, targetZ = pad.getZ() - 6.0;
            var tpArgs = new com.google.gson.JsonObject();
            tpArgs.addProperty("action", "teleport");
            tpArgs.addProperty("x", targetX);
            tpArgs.addProperty("y", targetY);
            tpArgs.addProperty("z", targetZ);
            var tpRes = FakePlayerService.handle(player, "fakeplayer_control", tpArgs);
            test.assertTrue("running".equals(tpRes.get("status").getAsString()) && tpRes.get("moving").getAsBoolean(),
                "Teleport should engage smooth cruise animation");
            test.assertTrue(fake.position().distanceTo(new net.minecraft.world.phys.Vec3(targetX, targetY, targetZ)) > 4.0,
                "FakePlayer teleported instantaneously instead of animating!");

            test.runAtTickTime(35, () -> {
                try {
                    var statusArgs = new com.google.gson.JsonObject();
                    statusArgs.addProperty("action", "status");
                    var after = FakePlayerService.handle(player, "fakeplayer_control", statusArgs);
                    test.assertTrue(after.has("moving") && !after.get("moving").getAsBoolean()
                        && fake.position().distanceTo(new net.minecraft.world.phys.Vec3(targetX, targetY, targetZ)) < 0.1,
                        "Animated robot FakePlayer did not smoothly arrive at target: " + after);
                    test.assertTrue("survival".equals(after.get("mode").getAsString()), "Strict robot kept creative privileges");
                    var target = BlockPos.containing(fake.getX(), fake.getEyeY(), fake.getZ()).north(3);
                    level.setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
                    var mine = new com.google.gson.JsonObject();
                    mine.addProperty("action","break");
                    mine.addProperty("x",target.getX()); mine.addProperty("y",target.getY()); mine.addProperty("z",target.getZ());
                    var equip = new com.google.gson.JsonObject();
                    equip.addProperty("action","equip"); equip.addProperty("item","minecraft:iron_pickaxe");
                    player.getInventory().setItem(8,new ItemStack(Items.IRON_PICKAXE));
                    test.assertTrue("rejected".equals(FakePlayerService.handle(player,"fakeplayer_control",equip).get("status").getAsString())
                        && "rejected".equals(FakePlayerService.handle(player,"fakeplayer_control",mine).get("status").getAsString())
                        && level.getBlockState(target).is(Blocks.STONE),"Robot mined with a tool never installed in the executor");
                    exec.setItem(0,player.getInventory().removeItemNoUpdate(8));
                    var mined = FakePlayerService.handle(player,"fakeplayer_control",mine);
                    test.assertTrue(!"rejected".equals(mined.get("status").getAsString()) && level.isEmptyBlock(target)
                        && exec.getItem(0).getDamageValue()==1 && fake.getMainHandItem().isEmpty(),"Robot did not return the worn tool: "+mined);
                    level.setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
                    exec.getItem(0).setDamageValue(exec.getItem(0).getMaxDamage()-1);
                    FakePlayerService.handle(player,"fakeplayer_control",mine);
                    test.assertTrue(level.isEmptyBlock(target) && exec.getItem(0).isEmpty(),"A broken executor tool was restored");
                    level.setBlockAndUpdate(target, Blocks.STONE.defaultBlockState());
                    player.getInventory().setItem(8,new ItemStack(Items.DIRT,3));
                    equip.addProperty("item","minecraft:dirt");
                    FakePlayerService.handle(player,"fakeplayer_control",equip);
                    mine.addProperty("action","use_block");
                    mine.addProperty("face","south");
                    var placed = FakePlayerService.handle(player,"fakeplayer_control",mine);
                    test.assertTrue(level.getBlockState(target.south()).is(Blocks.DIRT) && player.getInventory().countItem(Items.DIRT)==2,
                        "Robot did not consume exactly one owned block: "+placed);
                    level.removeBlock(target.south(),false);
                    level.removeBlock(target,false);
                    var cow = net.minecraft.world.entity.EntityType.COW.create(level);
                    cow.moveTo(target.getX()+0.5,fake.getY(),target.getZ()+0.5,0,0);
                    level.addFreshEntity(cow);
                    var attack = new com.google.gson.JsonObject();
                    attack.addProperty("action","attack"); attack.addProperty("entity_id",cow.getId());
                    var deniedAttack = FakePlayerService.handle(player,"fakeplayer_control",attack);
                    test.assertTrue("rejected".equals(deniedAttack.get("status").getAsString()),"Unarmed robot attacked without an installed weapon");
                    exec.setItem(0,new ItemStack(Items.IRON_SWORD));
                    float hp = cow.getHealth();
                    var attacked = FakePlayerService.handle(player,"fakeplayer_control",attack);
                    test.assertTrue(hp-cow.getHealth()>=5 && exec.getItem(0).getDamageValue()==1 && fake.getMainHandItem().isEmpty(),
                        "Robot failed to apply and wear its real weapon: "+attacked);
                    cow.discard();
                } finally {
                    cleanup.run();
                }
                test.succeed();
            });
        } catch (Throwable err) {
            cleanup.run();
            throw err;
        }
    }
}

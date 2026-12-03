package top.goldgom.aibotassist.test;

import top.goldgom.aibotassist.*;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import top.goldgom.aibotassist.api.AgentServerExtensions;

/** Exercises the same extension dispatcher and sided inventory that a survival client uses. */
public final class ExecutorHardwareScenario {
    public static JsonObject call(ServerPlayer p, String operation, JsonObject arguments) {
        var envelope = new JsonObject();
        envelope.addProperty("id", "aibotassist:" + operation);
        envelope.addProperty("arguments", arguments.toString());
        try { return AgentServerExtensions.execute(p, envelope); }
        catch (RuntimeException failure) { throw failure; }
        catch (Exception failure) { throw new AssertionError(failure); }
    }

    private static void pair(ServerPlayer p, BlockPos rack, ItemStack remote) {
        p.setItemInHand(InteractionHand.MAIN_HAND, remote);
        var hit = new BlockHitResult(rack.getCenter(), Direction.NORTH, rack, false);
        p.gameMode.useItemOn(p, p.serverLevel(), remote, InteractionHand.MAIN_HAND, hit);
    }

    public static void run(GameTestHelper t) {
        var level = t.getLevel();
        var rackPos = t.absolutePos(new BlockPos(2, 25, 2));
        var execPos = rackPos.above(6);
        var nodePos = rackPos.east(5);
        var owner = FakePlayers.create(level, new GameProfile(UUID.randomUUID(), "NodeTest"));
        StationEntity.placeStructure(level, rackPos, Direction.NORTH, true);
        StationEntity.placeExecutionUnit(level, execPos, Direction.NORTH, true);
        var exec = (StationEntity)level.getBlockEntity(execPos);
        exec.setLinkedServer(rackPos);
        ((StationEntity)level.getBlockEntity(StationEntity.executorPowerPos(execPos, Direction.NORTH))).insert(8000);
        owner.moveTo(nodePos.getX()+0.5, nodePos.getY(), nodePos.getZ()-1.5, 0, 0);
        var remote = new ItemStack(StationBlocks.REMOTE.get());
        pair(owner, rackPos, remote);
        owner.setItemInHand(InteractionHand.MAIN_HAND, remote);
        level.setBlockAndUpdate(nodePos, StationBlocks.REDSTONE_EXECUTOR.get().defaultBlockState());
        var hit = new BlockHitResult(nodePos.getCenter(), Direction.NORTH, nodePos, false);
        owner.gameMode.useItemOn(owner, level, remote, InteractionHand.MAIN_HAND, hit);
        var tag = new ItemStack(Items.NAME_TAG);
        tag.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Pump room"));
        owner.setItemInHand(InteractionHand.MAIN_HAND, tag);
        owner.gameMode.useItemOn(owner, level, tag, InteractionHand.MAIN_HAND, hit);
        owner.setItemInHand(InteractionHand.MAIN_HAND, remote);
        var query = new JsonObject();
        var nodes = call(owner, "redstone_nodes", query).getAsJsonArray("nodes");
        t.assertTrue(nodes.size() == 1, "Wireless terminal did not pair the node");
        t.assertTrue(nodes.get(0).getAsJsonObject().get("name").getAsString().equals("Pump room"), "Name tag was not visible to the AI");
        query.addProperty("id", nodes.get(0).getAsJsonObject().get("id").getAsString());
        query.addProperty("action", "rename"); query.addProperty("name", "Pump");
        t.assertTrue(call(owner, "redstone_nodes", query).get("name").getAsString().equals("Pump"), "Rename failed");
        query.addProperty("action", "set");
        var faces = new JsonObject();
        for (var face : Direction.values()) faces.addProperty(face.getName(), face.get3DDataValue()+1);
        query.add("outputs", faces);
        call(owner, "redstone_nodes", query);
        for (var face : Direction.values())
            t.assertTrue(level.getBestNeighborSignal(nodePos.relative(face)) == face.get3DDataValue()+1, "Wrong physical output: "+face);
        var singleFace = new JsonObject();
        singleFace.addProperty("east", 0);
        query.add("outputs", singleFace);
        call(owner, "redstone_nodes", query);
        for (var face : Direction.values())
            t.assertTrue(level.getBestNeighborSignal(nodePos.relative(face)) == (face == Direction.EAST ? 0 : face.get3DDataValue()+1),
                "Changing only east affected " + face);
        query.add("outputs", faces);
        faces.addProperty("down", 15); faces.addProperty("up", 16);
        boolean refused = false;
        try { call(owner, "redstone_nodes", query); } catch (IllegalArgumentException invalid) { refused = true; }
        t.assertTrue(refused && level.getBestNeighborSignal(nodePos.below()) == 1, "Invalid batch changed a face");
        var node = (WirelessRedstone)level.getBlockEntity(nodePos);
        var saved = node.saveWithFullMetadata(level.registryAccess());
        var state = node.getBlockState();
        level.removeBlockEntity(nodePos);
        var restored = net.minecraft.world.level.block.entity.BlockEntity.loadStatic(nodePos, state, saved, level.registryAccess());
        level.setBlockEntity(restored);
        t.assertTrue(level.getBestNeighborSignal(nodePos.above()) == 2 && call(owner, "redstone_nodes", new JsonObject())
            .getAsJsonArray("nodes").get(0).getAsJsonObject().get("name").getAsString().equals("Pump"), "Pairing, name or output did not persist");
        var other = rackPos.west(12);
        StationEntity.placeStructure(level, other, Direction.NORTH, true);
        pair(owner, other, remote);
        query.addProperty("action","rename"); query.addProperty("name","Wrong rack");
        boolean isolated = false;
        try { call(owner, "redstone_nodes", query); } catch (IllegalArgumentException wrongRack) { isolated = true; }
        t.assertTrue(isolated && call(owner,"redstone_nodes",new JsonObject()).getAsJsonArray("nodes").isEmpty(), "Node accessible from another rack");
        pair(owner, rackPos, remote);
        var port = StationEntity.executorExchangePos(execPos,Direction.NORTH);
        var barrelPos = port.east();
        level.setBlockAndUpdate(barrelPos, Blocks.BARREL.defaultBlockState());
        var barrel = (Container)level.getBlockEntity(barrelPos);
        owner.getInventory().setItem(5, new ItemStack(Items.GOLD_INGOT, 3));
        var storage = new JsonObject(); storage.addProperty("action","deposit"); storage.addProperty("slot",5);
        t.assertTrue(call(owner,"storage",storage).get("stored").getAsInt()==3 && barrel.countItem(Items.GOLD_INGOT)==3, "Sided deposit failed");
        storage.addProperty("action","list");
        t.assertTrue(call(owner,"storage",storage).getAsJsonObject("items").get("minecraft:gold_ingot").getAsInt()==3, "Warehouse list missed stock");
        storage.addProperty("action","count"); storage.addProperty("item","minecraft:gold_ingot");
        t.assertTrue(call(owner,"storage",storage).get("available_including_in_transit").getAsInt()==3 && barrel.countItem(Items.GOLD_INGOT)==3,"Preview changed stock");
        storage.addProperty("action","withdraw"); storage.addProperty("count",2);
        t.assertTrue(call(owner,"storage",storage).get("withdrawn").getAsInt()==2 && barrel.countItem(Items.GOLD_INGOT)==1 && owner.getInventory().countItem(Items.GOLD_INGOT)==2, "Sided withdrawal failed");
        // A full composter exposes an extractable inventory below, without a block entity.
        var topPort = StationEntity.executorBlueprint(Direction.NORTH).stream()
            .filter(part -> StationEntity.isExecutorShellBlock(part.block()))
            .map(part -> StationEntity.offset(execPos, Direction.NORTH, part.side(), part.up(), part.depth()))
            .filter(pos -> level.isEmptyBlock(pos.above())).findFirst().orElseThrow();
        level.setBlockAndUpdate(topPort, StationBlocks.EXCHANGE.get().defaultBlockState());
        var composter = topPort.above();
        var composterLevel = net.minecraft.world.level.block.ComposterBlock.LEVEL;
        level.setBlockAndUpdate(composter, Blocks.COMPOSTER.defaultBlockState().setValue(composterLevel, 8));
        storage.addProperty("item", "minecraft:bone_meal");
        storage.addProperty("count", 1);
        storage.addProperty("action", "count");
        t.assertTrue(call(owner, "storage", storage).get("available_including_in_transit").getAsInt() == 1
            && level.getBlockState(composter).getValue(composterLevel) == 8, "Preview failed on block-only storage");
        storage.addProperty("action", "withdraw");
        t.assertTrue(call(owner, "storage", storage).get("withdrawn").getAsInt() == 1
            && level.getBlockState(composter).getValue(composterLevel) == 0
            && owner.getInventory().countItem(Items.BONE_MEAL) == 1, "Could not extract from block-only storage");
        owner.discard();
        t.succeed();
    }
}

package top.goldgom.aibotassist.test;

import top.goldgom.aibotassist.*;

import com.google.gson.JsonObject;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class CraftingScenario {
    private static BlockPos deniedTable;
    private static int tableClicks;
    static {
        dev.architectury.event.events.common.InteractionEvent.RIGHT_CLICK_BLOCK.register((player, hand, pos, face) -> {
            if (player.getTags().contains(FakePlayers.WORKBENCH_ACTOR_TAG)) {
                tableClicks++;
                if (pos.equals(deniedTable)) return dev.architectury.event.EventResult.interruptFalse();
            }
            return dev.architectury.event.EventResult.pass();
        });
    }

    private static JsonObject craft(ServerPlayer player, String item) {
        var args = new JsonObject();
        args.addProperty("item", item);
        return ResourceTools.handle(player, "craft_items", args);
    }

    private static JsonObject target(BlockPos pos) {
        var args = new JsonObject();
        args.addProperty("x", pos.getX());
        args.addProperty("y", pos.getY());
        args.addProperty("z", pos.getZ());
        return args;
    }

    public static void run(GameTestHelper t) {
        var level = t.getLevel();
        var player = FakePlayers.create(level, new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "CraftTest"));
        var inv = player.getInventory();
        t.assertTrue(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && !player.hasPermissions(2), "Fixture must be a non-OP survival player");
        var server = player.server;
        var commands = server.getCommands();
        var console = server.createCommandSourceStack();
        try {
            var pos = t.absolutePos(new BlockPos(3, 12, 3));
            StationEntity.placeStructure(level, pos, Direction.NORTH, true);
            player.moveTo(pos.getX()+0.5, pos.getY(), pos.getZ()-2.5, 0, 0);
            var rack = (StationEntity)level.getBlockEntity(pos);
            var remote = new ItemStack(StationBlocks.REMOTE.get());
            remote.set(net.minecraft.core.component.DataComponents.LODESTONE_TRACKER,
                    new net.minecraft.world.item.component.LodestoneTracker(java.util.Optional.of(GlobalPos.of(level.dimension(),pos)),false));
            var stove = ResourceLocation.parse("farmersdelight:stove");
            for (int mode = 1; mode <= 4; mode++) {
                commands.performPrefixedCommand(console, "aibot survival tier " + mode);
                inv.clearContent();
                inv.setItem(8,remote.copy());
                inv.setItem(0, new ItemStack(Items.COBBLESTONE, 8));
                if (mode <= 2) {
                    var result = craft(player, "minecraft:furnace");
                    t.assertTrue(result.get("ok").getAsBoolean() && inv.countItem(Items.FURNACE) == 1, "Built-in grid: " + result);
                    if (BuiltInRegistries.ITEM.containsKey(stove)) {
                        inv.clearContent();
                        inv.setItem(0, new ItemStack(Items.IRON_INGOT, 3));
                        inv.setItem(1, new ItemStack(Items.BRICKS, 4));
                        inv.setItem(2, new ItemStack(Items.CAMPFIRE, 1));
                        result = craft(player, stove.toString());
                        t.assertTrue(result.get("ok").getAsBoolean() && inv.countItem(BuiltInRegistries.ITEM.get(stove)) == 1
                                && inv.countItem(Items.IRON_INGOT) + inv.countItem(Items.BRICKS) + inv.countItem(Items.CAMPFIRE) == 0,
                                "Farmer's Delight stove: " + result);
                    }
                    continue;
                }
                var socket = StationEntity.offset(pos, Direction.NORTH, 0, 1, 0);
                var near = player.blockPosition().west(2);
                var far = player.blockPosition().east(3);
                var wall = near.east();
                var distant = near.west(7);
                level.setBlockAndUpdate(distant,Blocks.CRAFTING_TABLE.defaultBlockState());
                var result = craft(player,"minecraft:furnace");
                t.assertTrue(result.has("error") && inv.countItem(Items.COBBLESTONE)==8, "No table and no unit: " + result);
                level.removeBlock(distant,false);
                level.setBlockAndUpdate(near,Blocks.CRAFTING_TABLE.defaultBlockState());
                level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(wall.above(),Blocks.STONE.defaultBlockState());
                result = craft(player,"minecraft:furnace");
                t.assertTrue(result.has("error") && inv.countItem(Items.COBBLESTONE)==8, "Crafted through a wall: " + result);
                level.removeBlock(wall.above(),false);
                level.removeBlock(wall,false);
                var query = new JsonObject();
                query.addProperty("item","minecraft:furnace");
                tableClicks=0;
                result = ResourceTools.handle(player,"plan_resources",query);
                t.assertTrue(result.get("ok").getAsBoolean() && tableClicks==0 && inv.countItem(Items.COBBLESTONE)==8, "Preview interacted or charged: " + result);
                inv.setItem(0,new ItemStack(Items.COBBLESTONE,7));
                result = craft(player,"minecraft:furnace");
                t.assertTrue(result.has("error") && tableClicks==0 && inv.countItem(Items.COBBLESTONE)==7,"Missing material caused a click or a charge: " + result);
                inv.setItem(0,new ItemStack(Items.COBBLESTONE,8));
                deniedTable = near;
                result = craft(player,"minecraft:furnace");
                t.assertTrue(result.has("error") && tableClicks==1 && inv.countItem(Items.COBBLESTONE)==8 && inv.countItem(Items.FURNACE)==0,"Protection bypassed: " + result);
                level.setBlockAndUpdate(far,Blocks.CRAFTING_TABLE.defaultBlockState());
                result = craft(player,"minecraft:furnace");
                t.assertTrue(result.has("craftingTable") && target(far).equals(result.get("craftingTable")) && inv.countItem(Items.FURNACE)==1
                        && inv.countItem(Items.COBBLESTONE)==0,"Fallback to second permitted table: " + result);
                deniedTable = null;
                if (dev.architectury.platform.Platform.isModLoaded("farmersdelight")) {
                    inv.clearContent();
                    inv.setItem(8,remote.copy());
                    inv.setItem(0,new ItemStack(Items.IRON_INGOT,3));
                    inv.setItem(1,new ItemStack(Items.BRICKS,4));
                    inv.setItem(2,new ItemStack(Items.CAMPFIRE));
                    result=craft(player,stove.toString());
                    t.assertTrue(result.has("craftingTable") && target(near).equals(result.get("craftingTable"))
                            && inv.countItem(BuiltInRegistries.ITEM.get(stove))==1 && inv.countItem(Items.BRICKS)==0,
                            "Mod recipe at a physical table: " + result);
                }
                inv.clearContent();
                inv.setItem(8,remote.copy());
                inv.setItem(0,new ItemStack(Items.OAK_LOG,2));
                result = craft(player,"minecraft:wooden_pickaxe");
                t.assertTrue(result.has("craftingTable") && target(near).equals(result.get("craftingTable")) && inv.countItem(Items.WOODEN_PICKAXE)==1
                        && inv.countItem(Items.OAK_LOG)==0 && inv.countItem(Items.STICK)==2 && inv.countItem(Items.OAK_PLANKS)==3,"Recursive nearest-table craft: " + result);
                inv.clearContent();
                inv.setItem(8,remote.copy());
                for (int i=0;i<3;i++) inv.setItem(i,new ItemStack(Items.MILK_BUCKET));
                inv.setItem(3,new ItemStack(Items.WHEAT,3));
                inv.setItem(4,new ItemStack(Items.SUGAR,2));
                inv.setItem(5,new ItemStack(Items.EGG));
                result = craft(player,"minecraft:cake");
                t.assertTrue(result.get("ok").getAsBoolean() && inv.countItem(Items.CAKE)==1 && inv.countItem(Items.BUCKET)==3, "Lost crafting remainders: " + result);
                inv.clearContent();
                inv.setItem(8,remote.copy());
                inv.setItem(0,new ItemStack(Items.COBBLESTONE,8));
                var execOrigin = pos.above(8);
                StationEntity.placeExecutionUnit(level, execOrigin, Direction.NORTH, true);
                ((StationEntity) level.getBlockEntity(StationEntity.executorPowerPos(execOrigin, Direction.NORTH))).insert(8000);
                var unit = (StationEntity) level.getBlockEntity(execOrigin);
                t.assertTrue(rack.grade() == 1 && unit.executorGrade() == 1 && rack.linkedExecutors().contains(unit)
                    && StationChip.available(0, "craft_items"),
                    "Standalone 3x3x3 AI Execution Unit wireless link or default crafting failed");
                tableClicks=0;
                inv.setItem(1, new ItemStack(Items.OAK_LOG));
                var exchange=(StationEntity)level.getBlockEntity(StationEntity.executorExchangePos(execOrigin,Direction.NORTH));
                exchange.setItem(0,new ItemStack(Items.GOLD_INGOT));
                var gold=new JsonObject();
                gold.addProperty("item","minecraft:gold_nugget");
                var preview=ResourceTools.handle(player,"plan_resources",gold);
                t.assertTrue(preview.has("executorMaterials") && preview.getAsJsonObject("executorMaterials").has("minecraft:gold_ingot")
                    && exchange.countItem(Items.GOLD_INGOT)==1,"Wireless stock preview: "+preview);
                var otherPos=execOrigin.above(16);
                StationEntity.placeStructure(level,otherPos,Direction.NORTH,true);
                var otherRack=(StationEntity)level.getBlockEntity(otherPos);
                t.assertTrue(!otherRack.linkedExecutors().contains(unit),"Two independent racks could spend the same wireless stock");
                unit.setLinkedServer(otherPos);
                t.assertTrue(otherRack.linkedExecutors().contains(unit) && !rack.linkedExecutors().contains(unit),
                    "Explicit pairing did not move the wireless executor to its chosen rack");
                unit.setLinkedServer(null);
                for (var part:StationEntity.blueprint(Direction.NORTH))
                    level.removeBlock(StationEntity.offset(otherPos,Direction.NORTH,part.side(),part.up(),part.depth()),false);
                level.removeBlock(StationEntity.wirelessPos(otherPos,Direction.NORTH),false);
                level.removeBlock(StationEntity.executorWirelessPos(execOrigin,Direction.NORTH),false);
                t.assertTrue(!rack.linkedExecutors().contains(unit) && craft(player,"minecraft:gold_nugget").has("error")
                    && exchange.countItem(Items.GOLD_INGOT)==1,"Disconnected stock was consumed");
                for(int h=0;h<=8;h++) level.setBlockAndUpdate(pos.north().above(h),StationBlocks.DATA_PIPE.get().defaultBlockState());
                var wired=craft(player,"minecraft:gold_nugget");
                t.assertTrue(rack.linkedExecutors().contains(unit) && wired.has("committed") && wired.get("committed").getAsBoolean()
                    && inv.countItem(Items.GOLD_NUGGET)==9 && exchange.isEmpty(),"Wired stock craft: "+wired);
                for(int h=0;h<=8;h++) level.removeBlock(pos.north().above(h),false);
                level.setBlockAndUpdate(StationEntity.executorWirelessPos(execOrigin,Direction.NORTH),StationBlocks.WIRELESS.get().defaultBlockState());
                result = craft(player, "minecraft:crafting_table");
                t.assertTrue(result.get("ok").getAsBoolean() && inv.countItem(Items.CRAFTING_TABLE)==1 && tableClicks==0, "Internal grid priority: " + result);
                result = craft(player,"minecraft:furnace");
                t.assertTrue(result.has("craftingTable") && tableClicks==1 && inv.countItem(Items.FURNACE)==1, "External 3x3 with a basic unit: " + result);
                level.removeBlock(near,false);
                level.removeBlock(far,false);
                inv.clearContent();
                inv.setItem(8,remote.copy());
                inv.setItem(0,new ItemStack(Items.COBBLESTONE,8));
                var module = StationBlocks.CRAFTING_MODULE.get();
                inv.selected=5;
                inv.setItem(5,new ItemStack(module));
                var hit = new net.minecraft.world.phys.BlockHitResult(execOrigin.getCenter(),Direction.NORTH,execOrigin,false);
                player.gameMode.useItemOn(player,level,player.getMainHandItem(),net.minecraft.world.InteractionHand.MAIN_HAND,hit);
                t.assertTrue(unit.hasCraftingModule() && inv.countItem(module)==0, "Module installation failed");
                result = craft(player, "minecraft:furnace");
                t.assertTrue(result.get("ok").getAsBoolean() && inv.countItem(Items.FURNACE)==1 && inv.countItem(Items.COBBLESTONE)==0, "Expanded unit: " + result);
                player.setShiftKeyDown(true);
                player.gameMode.useItemOn(player,level,ItemStack.EMPTY,net.minecraft.world.InteractionHand.MAIN_HAND,hit);
                player.setShiftKeyDown(false);
                t.assertTrue(!unit.hasCraftingModule() && inv.countItem(module)==1, "Module removal lost or duplicated item");
                inv.clearContent();
                inv.setItem(8,remote.copy());
                inv.setItem(0,new ItemStack(Items.COBBLESTONE,8));
                result=craft(player,"minecraft:furnace");
                t.assertTrue(result.has("error") && "crafting_module_or_reachable_table_required".equals(result.get("error").getAsString()), "Removed module remained usable");
                for (var spec : StationEntity.executorBlueprint(Direction.NORTH)) {
                    level.removeBlock(StationEntity.offset(execOrigin, Direction.NORTH, spec.side(), spec.up(), spec.depth()), false);
                }
                level.removeBlock(StationEntity.executorWirelessPos(execOrigin, Direction.NORTH), false);
            }
            commands.performPrefixedCommand(console, "aibot survival tier 1");
            inv.clearContent();
            inv.setItem(0,new ItemStack(Items.COBBLESTONE,7));
            var result=craft(player,"minecraft:furnace");
            t.assertTrue(!result.get("ok").getAsBoolean() && inv.countItem(Items.COBBLESTONE)==7 && inv.countItem(Items.FURNACE)==0, "Failed craft charged materials");
            var lever=pos.north(5);
            player.moveTo(lever.getX()+0.5, lever.getY(), lever.getZ()-2, 0, 0);
            level.setBlockAndUpdate(lever.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(lever, Blocks.LEVER.defaultBlockState().setValue(BlockStateProperties.ATTACH_FACE,net.minecraft.world.level.block.state.properties.AttachFace.FLOOR));
            var click=target(lever);
            var use=FakePlayerService.interactNearby(player,click);
            t.assertTrue(level.getBlockState(lever).getValue(BlockStateProperties.POWERED), "Survival actor did not switch lever: " + use);
            level.setBlockAndUpdate(lever, Blocks.WATER_CAULDRON.defaultBlockState().setValue(BlockStateProperties.LEVEL_CAULDRON,3));
            inv.setItem(7,new ItemStack(Items.BUCKET));
            click.addProperty("slot",7);
            use=FakePlayerService.interactNearby(player,click);
            t.assertTrue(level.getBlockState(lever).is(Blocks.CAULDRON) && inv.getItem(7).is(Items.WATER_BUCKET) && inv.countItem(Items.BUCKET)==0, "Real bucket exchange: " + use);
            level.setBlockAndUpdate(lever, Blocks.FLOWER_POT.defaultBlockState());
            inv.setItem(7,new ItemStack(Items.POPPY));
            use=FakePlayerService.interactNearby(player,click);
            t.assertTrue(level.getBlockState(lever).is(Blocks.POTTED_POPPY) && inv.getItem(7).isEmpty(), "Flower could not be delivered to pot: " + use);
            level.setBlockAndUpdate(lever, Blocks.STONE.defaultBlockState());
            inv.setItem(7,new ItemStack(Items.DIRT));
            use=FakePlayerService.interactNearby(player,click);
            t.assertTrue("rejected".equals(use.get("status").getAsString()) && inv.getItem(7).is(Items.DIRT) && level.isEmptyBlock(lever.north()), "Right click placed a construction block: " + use);
            player.moveTo(lever.getX()+0.5, lever.getY(), lever.getZ()-12, 0, 0);
            use=FakePlayerService.interactNearby(player,click);
            t.assertTrue("rejected".equals(use.get("status").getAsString()) && level.getBlockState(lever).is(Blocks.STONE), "Out of reach interaction succeeded");
        } finally {
            deniedTable=null;
            commands.performPrefixedCommand(console, "aibot survival tier 1");
            player.discard();
        }
        t.succeed();
    }
}

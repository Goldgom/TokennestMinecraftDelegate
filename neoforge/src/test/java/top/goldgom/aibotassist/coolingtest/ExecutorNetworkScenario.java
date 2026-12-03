package top.goldgom.aibotassist.coolingtest;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.blockentity.storage.DriveBlockEntity;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.simibubi.create.content.logistics.box.PackageItem;
import com.simibubi.create.content.logistics.packager.PackagerBlockEntity;
import com.simibubi.create.content.logistics.packagerLink.PackagerLinkBlockEntity;
import com.simibubi.create.content.logistics.stockTicker.StockTickerBlockEntity;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.*;
import top.goldgom.aibotassist.*;

final class ExecutorNetworkScenario {
    private record Fixture(ServerPlayer player, StationEntity port) {
        JsonObject use(String tool, String item) {
            var args=new JsonObject();
            args.addProperty("item",item);
            return ResourceTools.handle(player,tool,args);
        }
    }

    private static Fixture setup(GameTestHelper test, int height) {
        var level=test.getLevel();
        // Each logistics network extends outside the small test template. Keep concurrently ticking networks apart.
        var rack=test.absolutePos(new BlockPos(2,height,2));
        var exec=rack.above(6);
        StationEntity.placeStructure(level,rack,Direction.NORTH,true);
        StationEntity.placeExecutionUnit(level,exec,Direction.NORTH,true);
        ((StationEntity)level.getBlockEntity(StationEntity.executorPowerPos(exec,Direction.NORTH))).insert(8000);
        var player=FakePlayers.create(level,new GameProfile(UUID.randomUUID(),"SupplyTest"));
        player.moveTo(rack.getX(),rack.getY(),rack.getZ()-2,0,0);
        var terminal=new ItemStack(StationBlocks.REMOTE.get());
        terminal.set(DataComponents.LODESTONE_TRACKER,new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(),rack)),false));
        player.getInventory().setItem(8,terminal);
        var unit=(StationEntity)level.getBlockEntity(exec);
        unit.setLinkedServer(rack);
        return new Fixture(player,(StationEntity)level.getBlockEntity(StationEntity.executorExchangePos(exec,Direction.NORTH)));
    }

    private static Block block(String id) { return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)); }

    static void transporter(GameTestHelper test) {
        var f = setup(test, 90);
        var level = test.getLevel();
        var pipePos = f.port.getBlockPos().east();
        var barrelPos = pipePos.east();
        level.setBlockAndUpdate(barrelPos, Blocks.BARREL.defaultBlockState());
        var barrel = (Container) level.getBlockEntity(barrelPos);
        barrel.setItem(0, new ItemStack(Items.COPPER_INGOT, 3));
        level.setBlockAndUpdate(pipePos, block("mekanism:basic_logistical_transporter").defaultBlockState());
        var args = new JsonObject();
        args.addProperty("action", "count");
        args.addProperty("item", "minecraft:copper_ingot");
        var before = top.goldgom.aibotassist.test.ExecutorHardwareScenario.call(f.player, "storage", args);
        test.assertTrue(before.get("available_including_in_transit").getAsInt() == 0, "Pipe exposed undelivered stock");
        var pipe = (mekanism.common.tile.transmitter.TileEntityLogisticalTransporter) level.getBlockEntity(pipePos);
        pipe.getTransmitter().setConnectionTypeRaw(Direction.EAST, mekanism.common.lib.transmitter.ConnectionType.PULL);
        pipe.getTransmitter().refreshConnections();
        test.succeedWhen(() -> {
            test.assertTrue(f.port.countItem(Items.COPPER_INGOT) == 3, "Waiting for the transporter to deliver three ingots");
            args.addProperty("action", "withdraw");
            args.addProperty("count", 2);
            var taken = top.goldgom.aibotassist.test.ExecutorHardwareScenario.call(f.player, "storage", args);
            test.assertTrue(taken.get("withdrawn").getAsInt() == 2 && barrel.isEmpty()
                && f.port.countItem(Items.COPPER_INGOT) == 1 && f.player.getInventory().countItem(Items.COPPER_INGOT) == 2,
                "Transporter delivery and AI withdrawal did not conserve stock");
            f.player.discard();
        });
    }

    static void me(GameTestHelper test) {
        var f=setup(test, 110);
        var level=test.getLevel();
        var iface=f.port.getBlockPos().east();
        var drivePos=iface.east();
        level.setBlockAndUpdate(iface,block("ae2:interface").defaultBlockState());
        level.setBlockAndUpdate(drivePos,block("ae2:drive").defaultBlockState());
        level.setBlockAndUpdate(drivePos.above(),block("ae2:creative_energy_cell").defaultBlockState());
        var drive=(DriveBlockEntity)level.getBlockEntity(drivePos);
        drive.getInternalInventory().setItemDirect(0,new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("ae2:item_storage_cell_1k"))));
        test.runAfterDelay(65,()->{
            var node=((IActionHost)level.getBlockEntity(iface)).getActionableNode();
            test.assertTrue(node!=null && node.isActive(),"ME interface must be online");
            var storage=node.getGrid().getStorageService().getInventory();
            var key=AEItemKey.of(Items.GOLD_INGOT);
            var actor=IActionSource.ofPlayer(f.player());
            f.player.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            var deposit = new JsonObject();
            deposit.addProperty("action", "deposit");
            deposit.addProperty("slot", 2);
            var stored = top.goldgom.aibotassist.test.ExecutorHardwareScenario.call(f.player, "storage", deposit);
            test.assertTrue(stored.get("stored").getAsInt() == 3 && f.player.getInventory().getItem(2).isEmpty(),
                "ME deposit did not debit the source slot: " + stored);
            var preview=f.use("plan_resources","minecraft:gold_nugget");
            test.assertTrue(preview.has("executorMaterials") && storage.extract(key,3,Actionable.SIMULATE,actor)==3,"ME preview: "+preview);
            var result=f.use("craft_items","minecraft:gold_nugget");
            test.assertTrue(result.has("committed") && f.player.getInventory().countItem(Items.GOLD_NUGGET)==9
                && storage.extract(key,3,Actionable.SIMULATE,actor)==2,"ME debit or craft failed: "+result);
            level.removeBlock(iface,false);
            for (int i=0;i<36;i++) if (f.player.getInventory().getItem(i).is(Items.GOLD_NUGGET)) f.player.getInventory().removeItemNoUpdate(i);
            test.assertTrue(f.use("craft_items","minecraft:gold_ingot").has("error") && storage.extract(key,3,Actionable.SIMULATE,actor)==2,
                "Removed ME interface remained accessible");
            f.player.discard();
            test.succeed();
        });
    }

    static void qio(GameTestHelper test) {
        var f = setup(test, 130);
        var level = test.getLevel();
        var screenPos = f.port.getBlockPos().east();
        var drivePos = screenPos.east(2);
        level.setBlockAndUpdate(screenPos, block("mekanism:qio_dashboard").defaultBlockState());
        level.setBlockAndUpdate(drivePos, block("mekanism:qio_drive_array").defaultBlockState());
        var display = (mekanism.common.tile.qio.TileEntityQIODashboard)level.getBlockEntity(screenPos);
        var drives = (mekanism.common.tile.qio.TileEntityQIODriveArray)level.getBlockEntity(drivePos);
        var id = new mekanism.common.lib.frequency.Frequency.FrequencyIdentity("Executor-" + f.player.getUUID(),
            mekanism.api.security.SecurityMode.PUBLIC, null);
        // GameTestServer has no profile cache. Bootstrap an ownerless public frequency, then select it as the player.
        mekanism.common.lib.frequency.FrequencyType.QIO.getManager(null, mekanism.api.security.SecurityMode.PUBLIC)
            .getOrCreateFrequency(id, null);
        display.setFrequency(mekanism.common.lib.frequency.FrequencyType.QIO, id, f.player.getUUID());
        drives.setFrequency(mekanism.common.lib.frequency.FrequencyType.QIO, id, f.player.getUUID());
        var disk = BuiltInRegistries.ITEM.get(ResourceLocation.parse("mekanism:qio_drive_base"));
        drives.getDriveSlots().getFirst().setStack(new ItemStack(disk));
        test.runAfterDelay(30, () -> {
            var freq = display.getFrequency();
            var iron = new ItemStack(Items.IRON_INGOT);
            test.assertTrue(freq != null && freq.getTotalItemCountCapacity() > 0, "QIO drive did not join frequency");
            f.player.getInventory().setItem(2, iron.copyWithCount(3));
            var args = new JsonObject(); args.addProperty("action","deposit"); args.addProperty("slot",2);
            var stored = top.goldgom.aibotassist.test.ExecutorHardwareScenario.call(f.player,"storage",args);
            test.assertTrue(stored.get("stored").getAsInt()==3 && freq.getStored(iron)==3, "Dashboard QIO deposit failed");
            args.addProperty("action","withdraw"); args.addProperty("count",2); args.addProperty("item","minecraft:iron_ingot");
            var taken = top.goldgom.aibotassist.test.ExecutorHardwareScenario.call(f.player,"storage",args);
            test.assertTrue(taken.get("withdrawn").getAsInt()==2 && freq.getStored(iron)==1 && f.player.getInventory().countItem(Items.IRON_INGOT)==2, "Dashboard QIO withdrawal failed");
            f.player.discard();
            test.succeed();
        });
    }

    static void create(GameTestHelper test) {
        var f=setup(test, 150);
        var level=test.getLevel();
        var port=f.port.getBlockPos();
        var ticker=port.east();
        var packer=ticker.east(3);
        var receiver=port.below();
        var chest=packer.east();
        level.setBlockAndUpdate(ticker.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(ticker,block("create:stock_ticker").defaultBlockState());
        var pack=block("create:packager").defaultBlockState();
        level.setBlockAndUpdate(chest,Blocks.BARREL.defaultBlockState());
        ((Container)level.getBlockEntity(chest)).setItem(0,new ItemStack(Items.EMERALD,3));
        level.setBlockAndUpdate(packer,pack.setValue(BlockStateProperties.FACING,Direction.WEST));
        level.setBlockAndUpdate(receiver,pack.setValue(BlockStateProperties.FACING,Direction.DOWN));
        level.setBlockAndUpdate(packer.above(),block("create:stock_link").defaultBlockState()
            .setValue(BlockStateProperties.ATTACH_FACE,AttachFace.FLOOR));
        var link=(PackagerLinkBlockEntity)level.getBlockEntity(packer.above());
        ((StockTickerBlockEntity)level.getBlockEntity(ticker)).behaviour.freqId=link.behaviour.freqId;
        test.runAfterDelay(45,()->{
            var preview=f.use("plan_resources","minecraft:emerald");
            test.assertTrue(preview.has("executorMaterials") && ((Container)level.getBlockEntity(chest)).countItem(Items.EMERALD)==3,
                "Create preview stock: "+preview);
            var result=f.use("craft_items","minecraft:emerald");
            test.assertTrue(result.has("address") && f.port.incoming(Items.EMERALD)==1 && f.player.getInventory().countItem(Items.EMERALD)==0,
                "No physical parcel was requested: "+result);
            var repeated=f.use("craft_items","minecraft:emerald");
            test.assertTrue(repeated.has("address") && f.port.incoming(Items.EMERALD)==1,"Duplicate order: "+repeated);
        });
        test.runAfterDelay(85,()->{
            var sender=(PackagerBlockEntity)level.getBlockEntity(packer);
            var parcel=sender.inventory.extractItem(0,1,false);
            test.assertTrue(!parcel.isEmpty() && PackageItem.getAddress(parcel).equals(f.port.deliveryAddress()),"No correctly addressed parcel");
            var dest=(PackagerBlockEntity)level.getBlockEntity(receiver);
            test.assertTrue(dest.unwrapBox(parcel,true) && f.port.isEmpty() && f.port.incoming(Items.EMERALD)==1,"Unpack simulation mutated stock");
            test.assertTrue(dest.unwrapBox(parcel,false) && f.port.countItem(Items.EMERALD)==1 && f.port.incoming(Items.EMERALD)==0,"Physical unpack did not reconcile order");
            var finalResult=f.use("craft_items","minecraft:emerald");
            test.assertTrue(finalResult.has("committed") && f.player.getInventory().countItem(Items.EMERALD)==1 && f.port.isEmpty()
                && ((Container)level.getBlockEntity(chest)).countItem(Items.EMERALD)==2,"Delivered stock not conserved: "+finalResult);
            level.removeBlock(receiver,false);
            var two=new JsonObject();
            two.addProperty("item","minecraft:emerald");
            two.addProperty("count",2);
            test.assertTrue(ResourceTools.handle(f.player,"craft_items",two).has("error")
                && f.port.incoming(Items.EMERALD)==0 && ((Container)level.getBlockEntity(chest)).countItem(Items.EMERALD)==2,
                "Ordered a parcel without a receiving packager");
            f.player.discard();
            test.succeed();
        });
    }
}

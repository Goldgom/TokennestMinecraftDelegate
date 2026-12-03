package top.goldgom.aibotassist;

import java.util.*;
import com.google.gson.JsonObject;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

/** The same physical build, port and admission checks run in both dedicated game-test servers. */
public final class ClusterGameScenario {
    public static void run(GameTestHelper t) {
        var level=t.getLevel();
        var a=t.absolutePos(new BlockPos(4,70,1));
        var b=a.east(8);
        var execPos=a.above(8);
        var front=Direction.NORTH;
        // Vanilla's GameTest mock always reports isCreative(), even after a game mode change.
        var profile=new com.mojang.authlib.GameProfile(UUID.randomUUID(),"rack-tester");
        var cookie=net.minecraft.server.network.CommonListenerCookie.createInitial(profile,false);
        var p=new net.minecraft.server.level.ServerPlayer(level.getServer(),level,profile,cookie.clientInformation());
        var connection=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var channel=new io.netty.channel.embedded.EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection,p,cookie);
        var config=SurvivalAccess.settings(p.server);
        int original=config.tier;
        try {
            p.setGameMode(GameType.CREATIVE);
            var salvagePos=a.above(5);
            level.setBlockAndUpdate(salvagePos,Blocks.COBBLESTONE.defaultBlockState());
            t.assertTrue(Salvage.mine(p,level.getBlockState(salvagePos),salvagePos,ItemStack.EMPTY)
                && level.isEmptyBlock(salvagePos) && p.getInventory().countItem(Items.COBBLESTONE)==1,"Creative removal lost its block");
            for(int i=0;i<36;i++) p.getInventory().setItem(i,new ItemStack(Items.DIRT,64));
            level.setBlockAndUpdate(salvagePos,Blocks.COBBLESTONE.defaultBlockState());
            t.assertTrue(!Salvage.mine(p,level.getBlockState(salvagePos),salvagePos,ItemStack.EMPTY) && level.getBlockState(salvagePos).is(Blocks.COBBLESTONE),
                "Full creative inventory destroyed a block it could not store");
            level.removeBlock(salvagePos,false);
            p.getInventory().clearContent();
            var portableA=new ItemStack(StationBlocks.CREATIVE_REMOTE.get());var portableB=new ItemStack(StationBlocks.CREATIVE_REMOTE.get());
            p.getInventory().setItem(1,portableA);p.getInventory().setItem(2,portableB);
            SurvivalAccess.openPortable(p,portableB);
            var binding=new JsonObject();SurvivalAccess.dataProfile(p,binding);
            t.assertTrue(binding.get("data_id").getAsString().equals(StationDataIds.itemId(portableB).toString()) && !StationDataIds.itemId(portableA).equals(StationDataIds.itemId(portableB)),"Wrong portable terminal data profile");
            p.getInventory().clearContent();
            p.setGameMode(GameType.SURVIVAL);
            config.tier=3;
            for (var pos : List.of(a,b)) {
                StationEntity.placeStructure(level,pos,front,true);
                ((StationEntity)level.getBlockEntity(StationEntity.powerPos(pos,front))).insert(16000);
                ((StationEntity)level.getBlockEntity(StationEntity.coolantPos(pos,front))).changeFluid(false,StationEntity.BUCKET*4);
            }
            var main=(StationEntity)level.getBlockEntity(a);
            var other=(StationEntity)level.getBlockEntity(b);
            StationEntity.placeExecutionUnit(level,execPos,front,false);
            ((StationEntity)level.getBlockEntity(StationEntity.executorPowerPos(execPos,front))).insert(16000);
            var exec=(StationEntity)level.getBlockEntity(execPos);
            exec.executorDroneBays().getFirst().setItem(0,new ItemStack(StationBlocks.DRONE.get()));
            var grid=StationGrid.get(level);
            level.setBlockAndUpdate(a.offset(2,1,1),StationBlocks.INTERFACE.get().defaultBlockState());
            level.setBlockAndUpdate(b.offset(-2,1,1),StationBlocks.INTERFACE.get().defaultBlockState());
            // Wire Execution Unit (above a) to main Server via data_interface on shell slots + vertical data_link
            level.setBlockAndUpdate(StationEntity.offset(a,front,2,1,1),StationBlocks.INTERFACE.get().defaultBlockState());
            level.setBlockAndUpdate(StationEntity.offset(execPos,front,2,1,1),StationBlocks.INTERFACE.get().defaultBlockState());
            for (int dy = 1; dy <= 9; dy++) {
                level.setBlockAndUpdate(StationEntity.offset(a,front,3,dy,1),StationBlocks.DATA_PIPE.get().defaultBlockState());
            }
            for (int dx = 3; dx <= 4; dx++) level.setBlockAndUpdate(a.offset(dx,1,1),StationBlocks.DATA_PIPE.get().defaultBlockState());
            var link=a.offset(5,1,1);
            grid.update(level,main);grid.update(level,other);grid.updateExecutor(level,exec);
            t.assertTrue(grid.network(level,main).members().size()==1,"Unwired racks connected");
            t.assertTrue(main.linkedExecutors().contains(exec),"Wired AI Execution Unit was not discovered by server");
            level.setBlockAndUpdate(link,StationBlocks.DATA_PIPE.get().defaultBlockState());
            t.assertTrue(grid.network(level,main).capacity(false,0)==180,"Two base racks should supply 180");
            var remote=new ItemStack(StationBlocks.REMOTE.get());
            remote.set(DataComponents.LODESTONE_TRACKER,new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(),a)),false));
            p.getInventory().setItem(1,remote);
            var ore=a.above(6);
            level.setBlockAndUpdate(ore,Blocks.DIAMOND_ORE.defaultBlockState());
            t.assertTrue(Salvage.mine(p,level.getBlockState(ore),ore,ItemStack.EMPTY)
                && main.exchange().countItem(Items.DIAMOND)==0,"Incorrect tool produced ore drops");
            level.setBlockAndUpdate(ore,Blocks.DIAMOND_ORE.defaultBlockState());
            t.assertTrue(Salvage.mine(p,level.getBlockState(ore),ore,new ItemStack(Items.IRON_PICKAXE))
                && main.exchange().countItem(Items.DIAMOND)==1 && p.getInventory().countItem(Items.DIAMOND)==0,"Mined ore did not enter the workstation");
            var model="unlisted-engine";
            var inv=p.getInventory();
            var run=UUID.randomUUID();var child=UUID.randomUUID();
            deny(()->StationSessions.begin(p,run,"",false));
            StationSessions.begin(p,run,model,false);
            deny(()->StationSessions.begin(p,child,model,true));
            var memory=new JsonObject();
            memory.addProperty("revision","test-policy");memory.addProperty("action","api_memory");memory.addProperty("call","memory-game-test");
            memory.addProperty("operation","archive");memory.addProperty("run",run.toString());
            memory.addProperty("title","Station");memory.addProperty("summary","Verified");memory.addProperty("details","Powered rack");
            var archive=level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("aibotassist/memorys/"+p.getUUID()+"/task-"+run+".md");
            deny(()->memory(p,memory,false));
            memory.addProperty("action","api_memory_check");
            for (int mode : new int[]{3}) {
                config.tier=mode;
                t.assertTrue(memory(p,memory,false).isEmpty(),"Independent check returned archive data");
            }
            t.assertTrue(!java.nio.file.Files.exists(archive),"Independent login wrote a server archive");
            deny(()->memory(p,memory,true));
            memory.addProperty("action","api_memory");
            memory(p,memory,true);
            t.assertTrue(java.nio.file.Files.isRegularFile(archive),"Authorized archive was not saved in the player's world folder");
            StationSessions.checkChip(p, StationChip.of(top.goldgom.aibotassist.api.AgentCapability.MEMORY));
            StationEntity.placeStructure(level,b,front,2,true);
            t.assertTrue(other.grade()==2,"Intermediate upgrade missing");
            StationEntity.placeStructure(level,b,front,3,true);
            level.setBlockAndUpdate(b.offset(-2,1,1),StationBlocks.INTERFACE.get().defaultBlockState());
            t.assertTrue(other.grade()==3,"Advanced rack missing");
            p.moveTo(a.getX()+0.5,a.getY(),a.getZ()+0.5,0,0);
            var args=new JsonObject();args.addProperty("target",b.asLong());
            var panel=StationSessions.panel(p,a,"promote",args);
            t.assertTrue(panel.get("capacity").getAsInt()==1680,"Promoting remote primary did not change capacity");
            t.assertTrue(panel.get("fe").getAsInt()>0 && panel.get("coldMb").getAsInt()>0
                && panel.getAsJsonArray("chipMatrix").size()==StationChip.values().length,"Detailed server telemetry missing");
            deny(()->StationSessions.checkChip(p, StationChip.ORCHESTRATION));
            inv.setItem(5,new ItemStack(StationChip.ORCHESTRATION.item()));
            inv.setItem(6,new ItemStack(Items.IRON_AXE));
            // Querying and memory already ran without tools. Only the physical executor accepts this axe.
            var selected = new JsonObject();
            selected.addProperty("category", "chip");
            var equipSlot = new JsonObject();
            equipSlot.addProperty("inv_slot",6);
            deny(()->StationSessions.panel(p,a,"insert_module",equipSlot));
            selected.addProperty("category","chip");
            var autoRes=StationSessions.panel(p,a,"auto_equip",selected);
            t.assertTrue(autoRes.get("equipped").getAsInt()==1 && main.hasLocalChip(StationChip.ORCHESTRATION)
                && inv.getItem(6).is(Items.IRON_AXE),"Server equip must only touch its own modules");

            inv.setItem(7,new ItemStack(StationBlocks.CRAFTING_MODULE.get()));
            selected.addProperty("category","tool");
            var toolPanel=StationSessions.panel(p,execPos,"auto_equip",selected);
            t.assertTrue(toolPanel.get("equipped").getAsInt()==1 && exec.countItem(Items.IRON_AXE)==1
                && inv.getItem(6).isEmpty() && !exec.hasCraftingModule(), "Executor tool action consumed hardware or lost the tool");
            selected.addProperty("category","hardware");
            StationSessions.panel(p,execPos,"auto_equip",selected);
            t.assertTrue(exec.hasCraftingModule() && inv.getItem(7).isEmpty(),"Executor hardware action did not install a physical crafting module");
            var unslot=new JsonObject();
            unslot.addProperty("term_slot",0);
            StationSessions.panel(p,execPos,"remove_module",unslot);
            t.assertTrue(inv.countItem(Items.IRON_AXE)==1 && exec.countItem(Items.IRON_AXE)==0,"Unequipping lost the tool");
            // A rack upgraded in place keeps both its legacy chip and the contents of the new chip socket.
            main.setItem(11,main.removeItemNoUpdate(StationEntity.SUBAGENT_SLOT));
            main.setItem(StationEntity.SUBAGENT_SLOT,new ItemStack(Items.SHEARS));
            main.loadWithComponents(main.saveWithFullMetadata(level.registryAccess()),level.registryAccess());
            t.assertTrue(main.hasLocalChip(StationChip.ORCHESTRATION) && main.getItem(11).is(Items.SHEARS)
                && StationSessions.panel(p,a,"view",new JsonObject()).get("recoverySlots").getAsInt()==1,"Legacy equipment was lost during slot migration");
            main.removeItemNoUpdate(11);
            for (int i=1;i<9;i++) main.setItem(i,main.getItem(0).copy());
            for (int i=1;i<9;i++) main.removeItemNoUpdate(i);
            StationSessions.begin(p,child,model,true);
            t.assertTrue(StationSessions.used(level,grid.network(level,main))==200,"Child did not add a full model load");
            var sibling=UUID.randomUUID();
            StationSessions.begin(p,sibling,model,true,run);
            t.assertTrue(StationSessions.used(level,grid.network(level,main))==300,"Concurrent children did not reserve independently");
            deny(()->StationSessions.begin(p,UUID.randomUUID(),model,true,UUID.randomUUID()));
            StationSessions.end(p,sibling);
            var submittingRun=StationSessions.verify(p,run,model,false);
            StationSessions.end(p,child);StationSessions.end(p,run);
            t.assertTrue(StationSessions.used(level,grid.network(level,main))==0,"Reservation leaked after exit");
            t.assertTrue(submittingRun.connected(p),"A queued job lost its workstation when inference ended");
            var dataModule = main.dataModule();
            t.assertTrue(dataModule != null,"Workstation is missing its data module");
            var dataPos = dataModule.getBlockPos();
            var dataState = dataModule.getBlockState();
            level.removeBlock(dataPos, false);
            t.assertTrue(!submittingRun.connected(p),"A queued job accepted a disconnected data module");
            level.setBlockAndUpdate(dataPos, dataState);
            config.tier=1;
            deny(()->StationSessions.panel(p,a,"view",new JsonObject()));
            config.tier=2;
            var status = StationSessions.panel(p,a,"view",new JsonObject());
            t.assertTrue(status.get("pos").getAsLong() == a.asLong() && status.has("repair"), "Mode 2 physical terminal did not report its repair status");
            deny(()->StationSessions.panel(p,a,"auto_equip",new JsonObject()));
            config.tier=1;
            UUID mini=UUID.randomUUID();
            StationSessions.begin(p,mini,"gpt-4.1-mini",false);
            deny(()->StationSessions.begin(p,UUID.randomUUID(),"gpt-4.1",true,mini));
            StationSessions.end(p,mini);
            config.tier=3;
            level.removeBlock(link,false);
            t.assertTrue(grid.network(level,main).capacity(false,0)==100,"Disconnected rack still supplied capacity");
            var saved=grid.save(new net.minecraft.nbt.CompoundTag(),level.registryAccess()).getLongArray("Stations");
            t.assertTrue(Arrays.stream(saved).anyMatch(v->v==a.asLong()),"Formed terminal has no persistent ticket");
        } finally {
            StationSessions.leave(p);config.tier=original;
            p.server.getPlayerList().remove(p);
            channel.finishAndReleaseAll();
            for (var pos : List.of(a,b,execPos)) for(int z=0;z<=8;z++)for(int x=-3;x<=3;x++)for(int y=0;y<=6;y++)
                level.removeBlock(StationEntity.offset(pos,front,x,y,z),false);
            for (int dy = 1; dy <= 9; dy++) level.removeBlock(StationEntity.offset(a,front,3,dy,1),false);
            for (int dx = 2; dx <= 5; dx++) level.removeBlock(a.offset(dx,1,1),false);
        }
        t.succeed();
    }
    private static JsonObject memory(net.minecraft.server.level.ServerPlayer player, JsonObject packet, boolean shared) {
        try { return ServerApiService.memory(player,packet,shared,"test-policy"); }
        catch (java.io.IOException ex) { throw new AssertionError(ex); }
    }
    private static void deny(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Operation unexpectedly allowed");
    }
}

package top.goldgom.aibotassist.test;

import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import top.goldgom.aibotassist.*;
import top.goldgom.aibotassist.client.*;

/** Optional isolated client test, selected with -Daibotassist.hardwareSmoke=true. */
public final class DataProfileClientScenario {
    private static int step,waiting;
    private static boolean initialized;
    private static String expected,defaultId,firstId,secondId,portableId,threadId;
    private static ItemStack moved;
    private static final Path checkpoint=Path.of("profile-restart-checkpoint.txt");
    private static BlockPos a,b;
    private static final String message="rack-A-transcript",draft="rack-A-draft",name="Rack_Alpha";
    public static void tick() throws Exception {
        var mc=Minecraft.getInstance();
        if (mc.getSingleplayerServer()==null || mc.level==null || mc.player==null) return;
        if (Boolean.getBoolean("aibotassist.profileRestart")) {
            if (++waiting>1200) throw new AssertionError("Persisted workstation was not rebound at login");
            var saved=Files.readAllLines(checkpoint);
            if (!ClientSessions.ready() || !ClientSessions.dataId().equals(saved.get(0))) return;
            if (!ClientSessions.activeSessionId().equals(saved.get(1)) || !hasMessage()
                    || !draft.equals(ClientMod.chat.draft()) || !name.equals(ClientMod.settings.name))
                throw new AssertionError("Restart lost the module's active conversation, draft or settings");
            System.out.println("MODULE_RESTART_OK");
            mc.stop();
            return;
        }
        var server=mc.getSingleplayerServer();
        if (!initialized) {
            server.submit(()->{
                var p=server.getPlayerList().getPlayers().getFirst();
                p.getInventory().clearContent();
                p.setGameMode(GameType.CREATIVE);
                p.teleportTo(12.5,65,12.5);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"aibot survival tier 1");
            }).join();
            initialized=true;
            return;
        }
        if (++waiting>1200) throw new AssertionError("Timed out at phase "+step+" expected="+expected+" actual="+ClientSessions.dataId());
        if (expected!=null && !expected.equals(ClientSessions.dataId())) return;
        if (step==6 ? ClientSessions.ready() : !ClientSessions.ready()) return;
        waiting=0;
        switch(step++) {
            case 0 -> {
                defaultId=ClientSessions.dataId();
                if(defaultId.isEmpty()) throw new AssertionError("Missing default data identity");
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();
                    a=p.blockPosition().above(10); b=a.east(12);
                    for (var pos:java.util.List.of(a,b)){
                        p.serverLevel().removeBlock(StationEntity.offset(pos,Direction.NORTH,-1,2,1),false);
                        StationEntity.placeStructure(p.serverLevel(),pos,Direction.NORTH,true);
                        part(p,StationEntity.powerPos(pos,Direction.NORTH)).insert(1600);
                        part(p,StationEntity.coolantPos(pos,Direction.NORTH)).changeFluid(false,StationEntity.BUCKET);
                    }
                    p.getInventory().setItem(1,new ItemStack(StationBlocks.CREATIVE_REMOTE.get()));
                    return connect(p,a);
                }).join();
                firstId=expected;
                if (firstId.equals(defaultId)) throw new AssertionError("Physical station used the save default");
            }
            case 1 -> {
                mc.setScreen(null);
                if (!ClientSessions.createSession("Rack A")) throw new AssertionError("Could not create station conversation");
                threadId=ClientSessions.activeSessionId();
                ClientMod.chat.append(AgentChatState.Role.USER,message);
                ClientMod.chat.draft(draft);
                ClientMod.settings.name=name;ClientMod.settings.save();
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();
                    p.setGameMode(GameType.SURVIVAL);
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"aibot survival tier 2");
                    return connect(p,b);
                }).join();
                secondId=expected;
                if(firstId.equals(secondId)) throw new AssertionError("Both workstations have the same identity");
            }
            case 2 -> {
                if(name.equals(ClientMod.settings.name) || hasMessage() || draft.equals(ClientMod.chat.draft())
                        || ClientSessions.sessions().stream().anyMatch(t->t.id().equals(threadId)))
                    throw new AssertionError("B inherited A's conversation, index, draft or settings");
                mc.setScreen(null);
                ClientMod.settings.name="Rack_Beta"; ClientMod.settings.save();
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();
                    p.getInventory().selected=1;
                    var stack=p.getMainHandItem();
                    stack.use(p.level(),p,InteractionHand.MAIN_HAND);
                    return stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA).copyTag().getUUID("AIBotDataId").toString();
                }).join();
                portableId=expected;
                if (java.util.Set.of(firstId,secondId,defaultId).contains(portableId)) throw new AssertionError("Portable terminal reused an existing profile");
            }
            case 3 -> {
                if(hasMessage() || name.equals(ClientMod.settings.name)) throw new AssertionError("Portable inherited rack A");
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();
                    p.setGameMode(GameType.CREATIVE);
                    return connect(p,a);
                }).join();
            }
            case 4 -> {
                if(!name.equals(ClientMod.settings.name) || !draft.equals(ClientMod.chat.draft()) || !hasMessage()
                        || !threadId.equals(ClientSessions.activeSessionId())) throw new AssertionError("Opening A with portable in hand did not restore A");
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();
                    for(int i=2;i<=3;i++) {
                        var pos=i==2?a:b;
                        var stack=new ItemStack(StationBlocks.REMOTE.get());
                        p.getInventory().setItem(i,stack);p.getInventory().selected=i;
                        var hit=new BlockHitResult(pos.getCenter(),Direction.NORTH,pos,false);
                        p.serverLevel().getBlockState(pos).useItemOn(stack,p.serverLevel(),p,InteractionHand.MAIN_HAND,hit);
                    }
                    p.teleportTo(b.getX()+14.5,b.getY(),b.getZ());
                    p.getInventory().selected=0;
                    p.setItemInHand(InteractionHand.OFF_HAND,p.getInventory().removeItemNoUpdate(2));
                    p.getOffhandItem().use(p.level(),p,InteractionHand.OFF_HAND);
                    return firstId;
                }).join();
            }
            case 5 -> {
                // Await a new authoritative policy so the wireless assertion cannot pass using a stale local profile.
                if (!initializedWireless) {
                    initializedWireless=true;
                    policy=ClientServerApi.refresh();step--;return;
                }
                if (!policy.isDone()) { step--;return; }
                if (!firstId.equals(policy.join().get("data_id").getAsString())) throw new AssertionError("Wrong wireless terminal");
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();
                    var src=StationEntity.offset(a,Direction.NORTH,-1,2,1);
                    var world=p.serverLevel();
                    moved=Block.getDrops(world.getBlockState(src),world,src,world.getBlockEntity(src)).getFirst();
                    world.removeBlock(src,false);
                    return "";
                }).join();
            }
            case 6 -> {
                if (hasMessage() || !ClientSessions.sessions().isEmpty()) throw new AssertionError("Detached module retained its history");
                expected=server.submit(()->{
                    var p=server.getPlayerList().getPlayers().getFirst();var world=p.serverLevel();
                    var dst=StationEntity.offset(b,Direction.NORTH,-1,2,1);
                    var block=StationBlocks.DATA_MODULE.get();
                    world.removeBlock(dst,false);world.setBlockAndUpdate(dst,block.defaultBlockState());
                    block.setPlacedBy(world,dst,world.getBlockState(dst),p,moved);
                    p.getInventory().selected=0;
                    return connect(p,b);
                }).join();
                if(!firstId.equals(expected)) throw new AssertionError("Dropped module lost its identity");
            }
            case 7 -> {
                if(!name.equals(ClientMod.settings.name) || !draft.equals(ClientMod.chat.draft()) || !hasMessage()
                        || !threadId.equals(ClientSessions.activeSessionId())) throw new AssertionError("Transplant lost the conversation");
                mc.setScreen(null);
                Files.write(checkpoint,java.util.List.of(firstId,threadId));
                Files.writeString(Path.of("hardware-client-result.txt"),"Two racks, multiple threads, creative and wireless terminals, module removal and transplant passed");
                System.out.println("MODULE_BINDING_OK");
                mc.stop();
            }
        }
    }
    private static boolean initializedWireless;
    private static java.util.concurrent.CompletableFuture<com.google.gson.JsonObject> policy;
    private static boolean hasMessage() { return ClientMod.chat.messages().stream().anyMatch(m->message.equals(m.text())); }
    private static StationEntity part(ServerPlayer p,BlockPos pos){ return (StationEntity)p.serverLevel().getBlockEntity(pos); }
    private static String connect(ServerPlayer p,BlockPos pos) {
        p.teleportTo(pos.getX()+0.5,pos.getY(),pos.getZ()-1.5);
        p.setShiftKeyDown(false);
        var hit=new BlockHitResult(pos.getCenter(),Direction.NORTH,pos,false);
        var state=p.serverLevel().getBlockState(pos);
        if (state.useItemOn(p.getMainHandItem(),p.serverLevel(),p,InteractionHand.MAIN_HAND,hit)
                != net.minecraft.world.ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION)
            throw new AssertionError("Held item intercepted operation terminal");
        state.useWithoutItem(p.serverLevel(),p,hit);
        return part(p,StationEntity.offset(pos,Direction.NORTH,-1,2,1)).dataId().toString();
    }
    private DataProfileClientScenario(){}
}

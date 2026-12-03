package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import dev.architectury.networking.NetworkManager;
import java.lang.ref.WeakReference;
import java.util.*;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** The panel stays bound to the device the player actually opened. */
public enum UtilityDevice {
    GENERATOR("thermal_generator", true), EXTRACTOR("water_extractor", true), PUMP("water_pump", true),
    FLUID_PIPE("fluid_pipe", false), ENERGY_PIPE("energy_pipe", false), ITEM_PIPE("item_pipe", false);

    public final String path;
    private final boolean controlPanel;
    UtilityDevice(String path, boolean controlPanel) { this.path = path; this.controlPanel = controlPanel; }
    public boolean hasControlPanel() { return controlPanel; }
    public String id() { return "aibotassist:" + path; }
    public static UtilityDevice find(String id) {
        for (var type : values()) if (type.id().equals(id)) return type;
        return null;
    }

    private record Open(UUID token, WeakReference<StationEntity> machine, UtilityDevice type) {}
    private static final Map<ServerPlayer, Open> panels = new WeakHashMap<>();

    static InteractionResult open(Level world, BlockPos pos, Player player) {
        if (player instanceof ServerPlayer sp && world.getBlockEntity(pos) instanceof StationEntity machine) {
            var type = find(BuiltInRegistries.BLOCK.getKey(machine.getBlockState().getBlock()).toString());
            if (type == null || !type.hasControlPanel() || !machine.stillValid(sp) || !world.mayInteract(sp,pos)) return InteractionResult.PASS;
            var panel = new Open(UUID.randomUUID(), new WeakReference<>(machine), type);
            panels.put(sp,panel);
            var reply = type.snapshot(machine,panel.token);
            reply.addProperty("action","device_panel");
            if (NetworkManager.canPlayerReceive(sp,Wire.Down.TYPE)) NetworkManager.sendToPlayer(sp,new Wire.Down(reply.toString()));
        }
        return InteractionResult.sidedSuccess(world.isClientSide);
    }

    static JsonObject control(ServerPlayer player, JsonObject args) {
        var panel = panels.get(player);
        if (panel == null || !args.has("token") || !panel.token.toString().equals(args.get("token").getAsString()))
            throw new IllegalArgumentException("aibotassist.device.disconnected");
        var machine = panel.machine.get();
        var world = player.serverLevel();
        if (machine == null || machine.isRemoved() || machine.getLevel() != world || !world.hasChunkAt(machine.getBlockPos())
                || !machine.stillValid(player) || !world.mayInteract(player,machine.getBlockPos()))
            throw new IllegalArgumentException("aibotassist.device.disconnected");
        if (!args.has("command") || !args.get("command").isJsonPrimitive()) throw new IllegalArgumentException("aibotassist.device.invalid");
        String command = args.get("command").getAsString();
        if (!command.equals("view") && (player.isSpectator() || !player.mayBuild()))
            throw new IllegalArgumentException("aibotassist.device.read_only");
        switch(command) {
            case "view" -> {}
            case "start","stop" -> machine.setDevicePaused(command.equals("stop"));
            case "direction" -> {
                if (!args.has("direction") || !args.get("direction").isJsonPrimitive()) throw new IllegalArgumentException("aibotassist.device.invalid");
                var face = Direction.byName(args.get("direction").getAsString());
                if (face == null || !machine.getBlockState().hasProperty(BlockStateProperties.FACING))
                    throw new IllegalArgumentException("aibotassist.device.invalid");
                var state = machine.getBlockState().setValue(BlockStateProperties.FACING,face);
                if (state.getBlock() instanceof WaterTransport transport) state = transport.updateConnections(state,world,machine.getBlockPos());
                world.setBlockAndUpdate(machine.getBlockPos(),state);
            }
            case "load_fuel" -> {
                if (panel.type != GENERATOR) throw new IllegalArgumentException("aibotassist.device.invalid");
                var inv = player.getInventory();
                var stored = machine.getItem(0);
                for (int i=0;i<inv.items.size();i++) {
                    var stack=inv.getItem((inv.selected+i)%inv.items.size());
                    if (!isFuel(stack) || !stored.isEmpty() && !ItemStack.isSameItemSameComponents(stored,stack)) continue;
                    int amount=Math.min(stack.getCount(),stack.getMaxStackSize()-stored.getCount());
                    if (amount<=0) break;
                    if (stored.isEmpty()) machine.setItem(0,stack.split(amount));
                    else { stored.grow(amount); stack.shrink(amount); }
                    machine.setChanged();
                    inv.setChanged();
                    return panel.type.snapshot(machine,panel.token);
                }
                throw new IllegalArgumentException("aibotassist.device.no_fuel");
            }
            case "unload" -> {
                if (panel.type != GENERATOR && panel.type != ITEM_PIPE) throw new IllegalArgumentException("aibotassist.device.invalid");
                var inv=player.getInventory();
                var stack=machine.getItem(0);
                if (!stack.isEmpty()) {
                    int slot=inv.getSlotWithRemainingSpace(stack);
                    if (slot<0) slot=inv.getFreeSlot();
                    if (slot<0) throw new IllegalArgumentException("aibotassist.device.full_inventory");
                    var target=inv.getItem(slot);
                    if (target.isEmpty()) inv.setItem(slot,machine.removeItem(0,stack.getCount()));
                    else target.grow(machine.removeItem(0,target.getMaxStackSize()-target.getCount()).getCount());
                    machine.setChanged();
                    inv.setChanged();
                }
            }
            default -> throw new IllegalArgumentException("aibotassist.device.invalid");
        }
        return panel.type.snapshot(machine,panel.token);
    }

    static boolean isFuel(ItemStack stack) { return stack.is(Items.COAL) || stack.is(Items.CHARCOAL) || stack.is(Items.COAL_BLOCK); }

    private JsonObject snapshot(StationEntity machine, UUID token) {
        var data=new JsonObject();
        data.addProperty("token",token.toString());
        data.addProperty("device",id());
        data.addProperty("pos",machine.getBlockPos().asLong());
        data.addProperty("paused",machine.devicePaused());
        if (this==GENERATOR || this==ENERGY_PIPE) {
            data.addProperty("fe",machine.stored());
            data.addProperty("capacity",machine.capacity());
        }
        if (this==GENERATOR) data.addProperty("burn",machine.burnTicks());
        if (this==GENERATOR || this==ITEM_PIPE) {
            var stack=machine.getItem(0);
            data.addProperty("item",BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            data.addProperty("count",stack.getCount());
        }
        if (this==EXTRACTOR || this==PUMP || this==FLUID_PIPE) {
            data.addProperty("cold",machine.fluid(false)/81);
            data.addProperty("hot",machine.fluid(true)/81);
            data.addProperty("capacity",machine.fluidCapacity()/81);
        }
        if (machine.getBlockState().hasProperty(BlockStateProperties.FACING))
            data.addProperty("direction",machine.getBlockState().getValue(BlockStateProperties.FACING).getName());
        return data;
    }
}

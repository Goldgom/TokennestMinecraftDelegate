package top.goldgom.aibotassist.coolingtest;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.*;

@EventBusSubscriber(modid="aibotassist_cooling_test", value=Dist.CLIENT)
public final class EquipmentClientSmoke {
    private static int step, ticks;
    private static final BlockPos rackPos = new BlockPos(30,80,30);
    private static final BlockPos execPos = rackPos.east(8);

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("aibotassist.equipmentSmoke")) return;
        var mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (mc.level == null || mc.player == null || server == null || mc.getOverlay() != null) return;
        if (++ticks > 400) throw new AssertionError("Equipment UI timed out at step " + step + " with " + mc.screen);
        if (ticks < 8) return;
        switch (step) {
            case 0 -> server.submit(() -> {
                var p = server.getPlayerList().getPlayers().getFirst();
                var level = p.serverLevel();
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "aibot survival tier 3");
                StationEntity.placeStructure(level,rackPos,Direction.NORTH,true);
                StationEntity.placeExecutionUnit(level,execPos,Direction.NORTH,true);
                var rack = (StationEntity)level.getBlockEntity(rackPos);
                var exec = (StationEntity)level.getBlockEntity(execPos);
                rack.clearContent();
                exec.clearContent();
                exec.setLinkedServer(rackPos);
                ((StationEntity)level.getBlockEntity(StationEntity.powerPos(rackPos,Direction.NORTH))).insert(16000);
                ((StationEntity)level.getBlockEntity(StationEntity.coolantPos(rackPos,Direction.NORTH))).changeFluid(false,StationEntity.BUCKET);
                ((StationEntity)level.getBlockEntity(StationEntity.executorPowerPos(execPos,Direction.NORTH))).insert(16000);
                var stand = rackPos.east(4).north();
                level.setBlockAndUpdate(stand.below(),Blocks.STONE.defaultBlockState());
                p.teleportTo(stand.getX()+0.5,stand.getY(),stand.getZ()+0.5);
                p.getInventory().clearContent();
                p.getInventory().setItem(2,new ItemStack(StationChip.ORCHESTRATION.item()));
                p.getInventory().setItem(3,new ItemStack(Items.IRON_PICKAXE));
                p.getInventory().setItem(4,new ItemStack(StationBlocks.CRAFTING_MODULE.get()));
                p.setShiftKeyDown(true);
                level.getBlockState(rackPos).useWithoutItem(level,p,new BlockHitResult(rackPos.getCenter(),Direction.NORTH,rackPos,false));
                p.setShiftKeyDown(false);
            }).join();
            case 1 -> { if (!press(mc,"tab_modules")) return; }
            case 2 -> { capture(mc,"subagent"); if (!press(mc,"subagent_category")) return; }
            case 3 -> { if (!press(mc,"equip_category")) return; }
            case 4 -> {
                if (!server.submit(() -> ((StationEntity)server.overworld().getBlockEntity(rackPos))
                    .countItem(StationChip.ORCHESTRATION.item()) == 1).join()) { press(mc,"equip_category"); return; }
                capture(mc,"subagent");
                if (!press(mc,"configure_tools")) return;
            }
            case 5 -> {
                if (!has(mc,"hardware_category")) { press(mc,"configure_tools"); return; }
                if (!press(mc,"equip_category")) return;
            }
            case 6 -> {
                if (!server.submit(() -> {
                    var unit = (StationEntity)server.overworld().getBlockEntity(execPos);
                    return unit.countItem(Items.IRON_PICKAXE)==1 && !unit.hasCraftingModule();
                }).join()) { press(mc,"equip_category"); return; }
                capture(mc,"tools");
                if (!press(mc,"hardware_category")) return;
            }
            case 7 -> { if (!press(mc,"equip_category")) return; }
            case 8 -> {
                if (!server.submit(() -> ((StationEntity)server.overworld().getBlockEntity(execPos)).hasCraftingModule()).join()) {
                    press(mc,"equip_category"); return;
                }
                capture(mc,"hardware");
                System.out.println("EQUIPMENT_UI_OK");
                mc.stop();
            }
            default -> { return; }
        }
        step++;
        ticks=0;
    }

    private static AbstractButton button(Minecraft mc,String key) {
        if (mc.screen == null) return null;
        var text = Component.translatable("aibotassist.station."+key).getString();
        return mc.screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast)
            .filter(b -> b.visible && b.getMessage().getString().equals(text)).findFirst().orElse(null);
    }
    private static boolean has(Minecraft mc,String key) { return button(mc,key)!=null; }
    private static boolean press(Minecraft mc,String key) {
        var b = button(mc,key);
        if (b==null || !b.active) return false;
        b.onPress();
        return true;
    }
    private static void capture(Minecraft mc,String page) throws Exception {
        var out = Files.createDirectories(Path.of("equipment-pages")).resolve(page+".png");
        try (var png = Screenshot.takeScreenshot(mc.getMainRenderTarget())) { png.writeToFile(out.toFile()); }
    }
}

package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import dev.architectury.networking.NetworkManager;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.*;

public final class SurvivalAccess extends SavedData {
    int tier = 1, rate = 10, droneLimit = DroneFlight.MAX_DRONES;
    private UUID defaultId;
    private boolean starterChoiceResolved;
    private final Set<UUID> handbookGifted = new HashSet<>();
    private final Map<UUID,UUID> selectedTerminals=new HashMap<>();
    private final Map<UUID,GlobalPos> wired=new HashMap<>();

    static int tier(MinecraftServer server) {
        return settings(server).tier;
    }

    static boolean canManageWorld(ServerPlayer player) {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    static boolean starterChoiceVisible(ServerPlayer player) {
        return HandbookConfig.starterChoicePrompt()
            && !settings(player.server).starterChoiceResolved
            && canManageWorld(player);
    }

    static int resolveStarterChoice(ServerPlayer player, int selectedTier) {
        if (!canManageWorld(player)) {
            player.sendSystemMessage(Component.translatable("aibotassist.handbook.starter_no_permission").withStyle(net.minecraft.ChatFormatting.RED));
            return 0;
        }
        if (!HandbookConfig.starterChoicePrompt()) {
            player.sendSystemMessage(Component.translatable("aibotassist.handbook.starter_disabled").withStyle(net.minecraft.ChatFormatting.YELLOW));
            return 0;
        }
        var config = settings(player.server);
        if (config.starterChoiceResolved) {
            player.sendSystemMessage(Component.translatable("aibotassist.handbook.starter_already_done").withStyle(net.minecraft.ChatFormatting.YELLOW));
            return 0;
        }
        config.tier = normalizeTier(selectedTier);
        config.starterChoiceResolved = true;
        config.setDirty();
        Handbook.syncTierForAll(player.server);
        player.server.getPlayerList().getPlayers().forEach(p -> sync(p, false));
        player.sendSystemMessage(Component.translatable(
            "aibotassist.handbook.starter_mode_done",
            Component.translatable("aibotassist.survival.tier" + config.tier)
        ).withStyle(net.minecraft.ChatFormatting.AQUA));
        Handbook.sendClientUiAction(player, "mode_guide");
        return 1;
    }

    /** Backwards-compatible aliases for old handbook command links. */
    static int resolveStarterChoice(ServerPlayer player, boolean grantPortable) {
        int result = resolveStarterChoice(player, grantPortable ? 1 : 3);
        if (result == 1 && grantPortable && !hasCreativeTerminal(player)) {
            ItemStack portable = new ItemStack(StationBlocks.CREATIVE_REMOTE.get());
            StationDataIds.itemId(portable);
            if (!player.getInventory().add(portable)) player.drop(portable, false);
        }
        return result;
    }

    static void applyConfiguredMode(MinecraftServer server) {
        if (HandbookConfig.starterChoicePrompt()) return;
        var config = settings(server);
        int mode = HandbookConfig.starterMode();
        if (config.tier != mode || !config.starterChoiceResolved) {
            config.tier = mode;
            config.starterChoiceResolved = true;
            config.setDirty();
        }
    }

    static void sendStarterChoice(ServerPlayer player) {
        if (!starterChoiceVisible(player)) return;
        MutableComponent message = Component.translatable("aibotassist.handbook.starter_prompt");
        for (int mode = 1; mode <= 3; mode++) {
            message.append(Component.literal(" "));
            int selected = mode;
            message.append(Component.translatable("aibotassist.handbook.starter_prompt.mode" + mode)
                .withStyle(style -> style.withColor(net.minecraft.ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aibot starter_choice mode " + selected))));
        }
        player.sendSystemMessage(message);
    }

    static int setStarterChoiceEnabled(net.minecraft.commands.CommandSourceStack source, boolean enabled) {
        HandbookConfig.setStarterChoicePrompt(enabled);
        SurvivalAccess.applyConfiguredMode(source.getServer());
        Handbook.syncTierForAll(source.getServer());
        source.getServer().getPlayerList().getPlayers().forEach(p -> sync(p, false));
        source.sendSuccess(() -> Component.translatable(enabled
            ? "aibotassist.handbook.starter_config_on"
            : "aibotassist.handbook.starter_config_off"), true);
        return 1;
    }

    static int resetStarterChoice(net.minecraft.commands.CommandSourceStack source) {
        var config = settings(source.getServer());
        config.starterChoiceResolved = false;
        config.setDirty();
        Handbook.syncTierForAll(source.getServer());
        source.getServer().getPlayerList().getPlayers().forEach(p -> sync(p, false));
        source.sendSuccess(() -> Component.translatable("aibotassist.handbook.starter_reset_done"), true);
        return 1;
    }

    static boolean claimHandbookGift(ServerPlayer player) {
        var config = settings(player.server);
        if (!config.handbookGifted.add(player.getUUID())) return false;
        config.setDirty();
        return true;
    }
    UUID defaultDataId() {
        if (defaultId==null) { defaultId=UUID.randomUUID();setDirty(); }
        return defaultId;
    }
    static void dataProfile(ServerPlayer p, JsonObject packet) {
        var config=settings(p.server);
        UUID fallback=config.defaultDataId();
        UUID profile=dataId(p);
        packet.addProperty("data_id",profile==null ? "" : profile.toString());
        packet.addProperty("default_data_id",fallback.toString());
    }

    static UUID dataId(ServerPlayer p) {
        var config=settings(p.server);
        var station=active(p);
        ItemStack portable=selectedPortable(p,station);
        if (!portable.isEmpty()) return StationDataIds.itemId(portable);
        if (station!=null) {
            var module=station.dataModule();
            return module==null ? null : module.dataId();
        }
        return config.tier==1 || !survival(p) ? config.defaultDataId() : null;
    }

    private static ItemStack selectedPortable(ServerPlayer p,StationEntity station) {
        var config=settings(p.server);
        UUID preferred=config.selectedTerminals.get(p.getUUID());
        boolean automatic=config.tier>1 && survival(p) && station==null;
        if (preferred==null && !automatic) return ItemStack.EMPTY;
        ItemStack first=ItemStack.EMPTY;
        var held=p.getMainHandItem();
        if (held.is(StationBlocks.CREATIVE_REMOTE.get())) first=held;
        var inv=p.getInventory();
        java.util.Set<UUID> seen=new java.util.HashSet<>();
        ItemStack chosen=ItemStack.EMPTY;
        for (int i=0;i<=inv.getContainerSize();i++) {
            var item=i==inv.getContainerSize()?StationAccessory.equipped(p):inv.getItem(i);
            if (!item.is(StationBlocks.CREATIVE_REMOTE.get())) continue;
            UUID id=StationDataIds.itemId(item);
            if (!seen.add(id)) { id=UUID.randomUUID();StationDataIds.stamp(item,id);inv.setChanged(); }
            if (id.equals(preferred)) chosen=item;
            if (first.isEmpty()) first=item;
        }
        return !chosen.isEmpty() ? chosen : automatic ? first : ItemStack.EMPTY;
    }
    private static final Map<UUID, String> sent = new HashMap<>();

    static SurvivalAccess settings(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new Factory<>(SurvivalAccess::new, (tag, registry) -> {
            var settings = new SurvivalAccess();
            settings.tier = normalizeTier(tag.getInt("Tier"));
            settings.defaultId=tag.hasUUID("DefaultDataId")?tag.getUUID("DefaultDataId"):null;
            settings.rate = Math.clamp(tag.getInt("Rate"), 1, 20);
            if (tag.contains("DroneLimit")) settings.droneLimit = Math.clamp(tag.getInt("DroneLimit"), 1, DroneFlight.MAX_DRONES);
            var connections=tag.getCompound("Connections");
            for (String key : connections.getAllKeys()) {
                var connection=connections.getCompound(key);
                try {
                    UUID player=UUID.fromString(key);
                    if (connection.hasUUID("Portable")) settings.selectedTerminals.put(player,connection.getUUID("Portable"));
                    else if (connection.contains("Pos",net.minecraft.nbt.Tag.TAG_LONG)) {
                        var dimension=net.minecraft.resources.ResourceLocation.tryParse(connection.getString("Dimension"));
                        if (dimension!=null) settings.wired.put(player,GlobalPos.of(
                            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,dimension),
                            BlockPos.of(connection.getLong("Pos"))));
                    }
                } catch (IllegalArgumentException ignored) {}
            }
            var gifted = tag.getList("HandbookGifted", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < gifted.size(); i++) {
                try { settings.handbookGifted.add(UUID.fromString(gifted.getString(i))); } catch (IllegalArgumentException ignored) {}
            }
            settings.starterChoiceResolved = tag.getBoolean("StarterChoiceResolved");
            return settings;
        }, null), "aibotassist_survival");
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var connections=new CompoundTag();
        wired.forEach((player,pos)->{
            var connection=new CompoundTag();
            connection.putString("Dimension",pos.dimension().location().toString());
            connection.putLong("Pos",pos.pos().asLong());
            connections.put(player.toString(),connection);
        });
        selectedTerminals.forEach((player,id)->{
            var connection=new CompoundTag();
            connection.putUUID("Portable",id);
            connections.put(player.toString(),connection);
        });
        tag.put("Connections",connections);
        if(defaultId!=null) tag.putUUID("DefaultDataId",defaultId);
        tag.putInt("Tier", tier);
        tag.putInt("Rate", rate);
        tag.putInt("DroneLimit", droneLimit);
        var gifted = new net.minecraft.nbt.ListTag();
        for (UUID id : handbookGifted) gifted.add(net.minecraft.nbt.StringTag.valueOf(id.toString()));
        tag.put("HandbookGifted", gifted);
        tag.putBoolean("StarterChoiceResolved", starterChoiceResolved);
        return tag;
    }

    static boolean survival(ServerPlayer player) {
        return player.gameMode.getGameModeForPlayer().isSurvival();
    }

    public static boolean hasCreativeTerminal(ServerPlayer player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(StationBlocks.CREATIVE_REMOTE.get())) return true;
        }
        return StationAccessory.equipped(player).is(StationBlocks.CREATIVE_REMOTE.get());
    }

    public static boolean strict(ServerPlayer player) {
        return survival(player) && !hasCreativeTerminal(player) && settings(player.server).tier >= 3;
    }
    public static int activeDroneCount(ServerPlayer player) {
        if (!strict(player)) return 64;
        StationEntity s = active(player);
        return s == null ? 0 : s.droneCount(Math.max(1, s.grade()));
    }

    public static int droneBatchSize(int drones) {
        return Math.clamp(1 + Math.max(0, drones) / 4, 1, 32);
    }

    public static int effectiveRate(int baseRate, int drones) {
        int clampedDrones = Math.max(1, drones);
        return Math.clamp(2 + (clampedDrones * Math.max(4, baseRate)) / 6, 2, 80);
    }

    static int configureDrones(net.minecraft.commands.CommandSourceStack source, Integer limit) {
        var config = settings(source.getServer());
        if (limit != null) {
            config.droneLimit = limit;
            config.setDirty();
        }
        source.sendSuccess(() -> Component.translatable("aibotassist.survival.drone_limit", config.droneLimit), limit != null);
        return config.droneLimit;
    }

    static void clear() { sent.clear(); }
    static void leave(ServerPlayer player) { sent.remove(player.getUUID()); }
    static void pair(ServerPlayer player, BlockPos pos, ItemStack remote) {
        if (!(player.serverLevel().getBlockEntity(pos) instanceof StationEntity station) || !station.wireless()) {
            BuildService.tell(player, "请先在算力服务器顶脊安装无线控制器");
            return;
        }
        remote.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(GlobalPos.of(player.level().dimension(), pos)), false));
        BuildService.tell(player, "无线控制终端已配对");
        bindQuietly(player,station);
    }

    static void pairExecutionUnit(ServerPlayer player, StationEntity unit, ItemStack remote) {
        if (unit.executorGrade() == 0) {
            BuildService.tell(player, "请先完整搭建「AI 执行单元」多方块结构");
            return;
        }
        if (!unit.wireless()) {
            BuildService.tell(player, "请先在「AI 执行单元」顶部安装无线控制器");
            return;
        }
        StationEntity targetServer = remote(player, remote);
        if (targetServer == null) {
            BuildService.tell(player, "请先手持此无线终端右键已安装无线控制器的算力服务器，再右键 AI 执行单元完成无线组网");
            return;
        }
        if (unit.getBlockPos().distSqr(targetServer.getBlockPos()) > 128.0 * 128.0) {
            BuildService.tell(player, "超出无线直连最大距离（128 格），请缩短距离或改用高速数据线连接");
            return;
        }
        unit.setLinkedServer(targetServer.getBlockPos());
        StationGrid.get(player.serverLevel()).updateExecutor(player.serverLevel(), unit);
        BuildService.tell(player, "AI 执行单元已无线连接至算力服务器 [" + targetServer.getBlockPos().toShortString() + "]");
        sync(player, false);
    }

    static boolean isPortableSelected(ServerPlayer player) {
        return !selectedPortable(player,active(player)).isEmpty();
    }

    static void openPortable(ServerPlayer player,ItemStack stack) {
        var config=settings(player.server);
        config.selectedTerminals.put(player.getUUID(),StationDataIds.itemId(stack));
        config.wired.remove(player.getUUID());
        config.setDirty();
        sync(player, true);
    }

    static void connect(ServerPlayer player, StationEntity station) {
        selectStation(player,station);
        if (station.grade() > 0) station.markWorking(60);
        sync(player, true);
    }

    static void useOperationTerminal(ServerPlayer player, StationEntity station) {
        if (settings(player.server).tier < 2 || !survival(player) || hasCreativeTerminal(player)) {
            connect(player, station);
            return;
        }
        selectStation(player, station);
        if (!denial(player).isEmpty()) {
            StationSessions.openPanel(player, station.getBlockPos());
            return;
        }
        station.markWorking(60);
        sync(player, true, station.getBlockPos());
    }

    static void bindQuietly(ServerPlayer player, StationEntity station) {
        selectStation(player,station);
        sync(player, false);
    }

    private static void selectStation(ServerPlayer player, StationEntity station) {
        var config=settings(player.server);
        config.selectedTerminals.remove(player.getUUID());
        config.wired.put(player.getUUID(),GlobalPos.of(player.level().dimension(),station.getBlockPos()));
        config.setDirty();
    }

    static void openWireless(ServerPlayer player,ItemStack stack) {
        var station=remote(player,stack);
        if (station==null) {
            BuildService.tell(player,"请先将无线终端与已安装无线控制器的工作站配对");
            return;
        }
        connect(player,station);
    }

    private static StationEntity station(ServerPlayer player, GlobalPos target) {
        if (target == null || target.dimension() != player.level().dimension() || !player.serverLevel().hasChunkAt(target.pos())) return null;
        var level = player.serverLevel();
        return level.getBlockState(target.pos()).is(StationBlocks.TERMINAL.get()) && level.getBlockEntity(target.pos()) instanceof StationEntity s ? s : null;
    }

    static StationEntity remote(ServerPlayer player, ItemStack stack) {
        if (!stack.is(StationBlocks.REMOTE.get())) return null;
        var binding = stack.get(DataComponents.LODESTONE_TRACKER);
        var s = binding == null ? null : station(player, binding.target().orElse(null));
        return s != null && s.wireless() ? s : null;
    }

    static StationEntity active(ServerPlayer player) {
        var local = station(player, settings(player.server).wired.get(player.getUUID()));
        if (local != null && player.distanceToSqr(local.getBlockPos().getCenter()) <= 36) return local;
        return wirelessStation(player);
    }

    static StationEntity wirelessStation(ServerPlayer player) {
        var preferred=settings(player.server).wired.get(player.getUUID());
        var inv=player.getInventory();
        StationEntity first=null;
        for (int i=0;i<=9;i++) {
            var item=i==9 ? StationAccessory.equipped(player) : inv.getItem((inv.selected+i)%9);
            var target=remote(player,item);
            if (target==null) continue;
            if (preferred!=null && target.getBlockPos().equals(preferred.pos())
                    && player.level().dimension().equals(preferred.dimension())) return target;
            if (first==null) first=target;
        }
        // An explicitly used offhand terminal stays connected while held. An unselected one
        // does not override the normal hotbar/accessory shortcut.
        if (preferred!=null && player.level().dimension().equals(preferred.dimension())) {
            var offhand=remote(player,player.getOffhandItem());
            if (offhand!=null && offhand.getBlockPos().equals(preferred.pos())) return offhand;
        }
        return first;
    }

    public static String denial(ServerPlayer player) {
        int tier = settings(player.server).tier;
        if (tier == 1 || !survival(player) || hasCreativeTerminal(player)) {
            return dataId(player)==null ? "所连工作站缺少数据模块，请安装后再打开聊天" : "";
        }
        StationEntity s = active(player);
        return s == null ? "请使用操作终端，或携带已配对的无线终端 / 创造便携终端" : s.supply(tier);
    }

    static void sync(ServerPlayer player, boolean open) {
        sync(player, open, null);
    }

    private static void sync(ServerPlayer player, boolean open, BlockPos operationTerminal) {
        // Automation can use a terminal or install a module without owning a client connection.
        if (player.server.getPlayerList().getPlayer(player.getUUID())!=player) return;
        var config = settings(player.server);
        boolean creativePortable = hasCreativeTerminal(player);
        String reason = denial(player);
        boolean shortcut = config.tier == 1 || !survival(player) || creativePortable || wirelessStation(player) != null;
        int chips = strict(player) ? (StationSessions.canUse(player, StationChip.ORCHESTRATION)
            ? StationChip.DELEGATION_BIT : 0) : -1;
        boolean starterEnabled = HandbookConfig.starterChoicePrompt();
        boolean starterPending = starterChoiceVisible(player);
        JsonObject packet = new JsonObject();
        dataProfile(player,packet);
        String key = packet.get("data_id").getAsString()+"|"+config.tier + "|" + config.rate + "|" + shortcut + "|" + chips + "|" + starterEnabled + "|" + starterPending + "|" + reason;
        if (!open && key.equals(sent.get(player.getUUID()))) return;
        sent.put(player.getUUID(), key);
        packet.addProperty("action", "survival_status");
        packet.addProperty("tier", config.tier);
        packet.addProperty("chips",chips);
        packet.addProperty("rate", config.rate);
        packet.addProperty("shortcut", shortcut);
        packet.addProperty("starter_choice_enabled", starterEnabled);
        packet.addProperty("starter_choice_pending", starterPending);
        packet.addProperty("reason", reason);
        packet.addProperty("open", open && reason.isEmpty());
        if (operationTerminal != null) packet.addProperty("check_terminal", operationTerminal.asLong());
        if (NetworkManager.canPlayerReceive(player, Wire.Down.TYPE)) {
            NetworkManager.sendToPlayer(player, new Wire.Down(packet.toString()));
        }
        if (open && !reason.isEmpty()) BuildService.tell(player, reason);
    }
    static int configure(net.minecraft.commands.CommandSourceStack source, boolean changeTier, int value) {
        var config = settings(source.getServer());
        if (changeTier) config.tier = normalizeTier(value); else config.rate = value;
        config.setDirty();
        if (changeTier) Handbook.syncTierForAll(source.getServer());
        source.getServer().getPlayerList().getPlayers().forEach(p -> sync(p, false));
        source.sendSuccess(() -> Component.translatable("aibotassist.survival.tier" + config.tier)
            .append(Component.translatable("aibotassist.survival.rate_suffix", config.rate)), true);
        return 1;
    }

    private static int normalizeTier(int value) {
        // Tier 4 was the old name for the cluster mode. Keep old saves and commands usable.
        if (value >= 4) return 3;
        return Math.clamp(value, 1, 3);
    }
}

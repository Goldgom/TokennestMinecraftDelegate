package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Server-thread admission and hardware module telemetry for AI Compute Servers and AI Execution Units. */
final class StationSessions {
    private static final List<TagKey<Item>> TOOL_TAGS = List.of(
        ItemTags.PICKAXES, ItemTags.AXES, ItemTags.SHOVELS, ItemTags.HOES, ItemTags.SWORDS
    );

    record Run(UUID id, ServerLevel level, BlockPos terminal, String model, int units, boolean child, String instance, BlockPos displayTerminal, String displayFamily) {
        boolean connected(ServerPlayer player) {
            var station = SurvivalAccess.active(player);
            return station != null && player.serverLevel() == level && station.getBlockPos().equals(terminal)
                && instance.equals(StationSessions.instance(player));
        }
    }

    private static String instance(ServerPlayer p) {
        return Objects.toString(SurvivalAccess.dataId(p), "");
    }

    private static void payUnclustered(ServerPlayer p, String instance, int extra) {
        if (!SurvivalAccess.survival(p) || SurvivalAccess.hasCreativeTerminal(p) || SurvivalAccess.settings(p.server).tier < 2) return;
        var station = SurvivalAccess.active(p);
        if (station == null) throw new IllegalArgumentException("工作站已断开");
        String failure = station.power(1, unclusteredDemand(p, instance, extra), true);
        if (!failure.isEmpty()) throw new IllegalArgumentException(failure);
    }

    private static int unclusteredDemand(ServerPlayer p, String instance, int additionalLoad) {
        long total = additionalLoad;
        for (var list : runs.values()) for (var run : list)
            if (run.level == p.serverLevel() && run.instance.equals(instance)) total += run.units;
        return (int) Math.min(1_000_000, total);
    }

    private static final Map<UUID, List<Run>> runs = new HashMap<>();

    static boolean clustered(ServerPlayer p) { return SurvivalAccess.strict(p) && SurvivalAccess.settings(p.server).tier == 3; }

    static void checkChip(ServerPlayer p, StationChip chip) {
        if (canUse(p, chip)) return;
        throw new IllegalArgumentException("使用子代理需要在当前服务器装入协同编排芯片");
    }

    static boolean canUse(ServerPlayer p, StationChip chip) {
        if (chip == null || !SurvivalAccess.strict(p)) return true;
        var station = SurvivalAccess.active(p);
        return station != null && station.hasLocalChip(chip);
    }

    static int used(ServerLevel level, StationGrid.Network grid) {
        var positions = new HashSet<BlockPos>();
        for (var s : grid.members()) positions.add(s.getBlockPos());
        int sum = 0;
        for (var list : runs.values()) for (var run : list)
            if (run.level == level && positions.contains(run.terminal)) sum += run.units;
        return sum;
    }

    static String screenModel(ServerLevel level, BlockPos terminal) {
        Run selected = null;
        for (var list : runs.values()) {
            for (var run : list) {
                if (run.level != level || !terminal.equals(run.displayTerminal)) continue;
                // Keep the main model on screen when it delegates or several players share a rack.
                if (selected == null || selected.child && !run.child
                        || selected.child == run.child && run.id.compareTo(selected.id) < 0) selected = run;
            }
        }
        return selected == null ? "" : selected.displayFamily;
    }

    static int serverActiveLoad(ServerLevel level, StationEntity station) {
        BlockPos pos = station.getBlockPos();
        int sum = 0;
        for (var list : runs.values()) {
            for (var run : list) {
                if (run.level == level && pos.equals(run.terminal)) sum += run.units;
            }
        }
        return sum;
    }

    static void begin(ServerPlayer p, UUID id, String model, boolean child) {
        begin(p, id, model, child, null);
    }

    static void begin(ServerPlayer p, UUID id, String model, boolean child, UUID parentId) {
        String denial = SurvivalAccess.denial(p);
        if (!denial.isEmpty()) throw new IllegalArgumentException(denial);
        if (child) checkChip(p, StationChip.ORCHESTRATION);
        if (model.isBlank() || model.length() > 100 || model.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("无效的模型 ID");
        var list = runs.getOrDefault(p.getUUID(), List.of());
        if (list.stream().anyMatch(v -> v.id.equals(id)) || !child && !list.isEmpty())
            throw new IllegalArgumentException("已有推理任务占用该槽位");
        var level = p.serverLevel();
        boolean clustered = clustered(p);
        var station = clustered ? SurvivalAccess.active(p) : null;
        var terminal = station == null ? null : station.getBlockPos();
        String profile = instance(p);
        if (child) {
            var parent = list.stream().filter(v -> !v.child).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("子代理需要正在运行的主代理"));
            if ((parentId == null ? !parent.model.equals(model) : !parent.id.equals(parentId))
                || parent.level != level || !profile.equals(parent.instance) || !Objects.equals(parent.terminal, terminal))
                throw new IllegalArgumentException("子代理与主任务连接不匹配");
            if (!ModelRatings.permits(parent.model, model))
                throw new IllegalArgumentException("子模型能力超出主模型或无法确认评分");
            if (list.size() - 1 >= ModelRatings.MAX_CHILDREN)
                throw new IllegalArgumentException("并行子代理已满");
        }
        int units = WorkstationRules.modelLoad(model);
        if (station != null) {
            var grid = StationGrid.get(level).network(level, station);
            int used = used(level, grid), capacity = grid.capacity(false, 0);
            if (units > capacity - used)
                throw new IllegalArgumentException("算力不足 · 需要 " + units + "，可用 " + Math.max(0, capacity - used) + "/" + capacity);
            grid.capacity(true, used + units);
        } else payUnclustered(p, profile, units);
        var activeStation = SurvivalAccess.isPortableSelected(p) ? null : SurvivalAccess.active(p);
        runs.computeIfAbsent(p.getUUID(), ignored -> new ArrayList<>()).add(new Run(id, level, terminal, model, units, child, profile,
            activeStation == null ? null : activeStation.getBlockPos(), ModelPowerCatalog.displayFamily(model)));
        if (activeStation != null) {
            activeStation.markWorking(100);
            for (var member : StationGrid.get(level).network(level, activeStation).members()) member.markWorking(100);
        }
    }

    static Run verify(ServerPlayer p, UUID id, String model, boolean child) {
        if (!clustered(p)) {
            String profile = instance(p);
            for (var run : runs.getOrDefault(p.getUUID(), List.of()))
                if ((id == null || id.equals(run.id)) && !profile.equals(run.instance))
                    throw new IllegalArgumentException("工作站数据模块已切换");
            return null;
        }
        for (var run : runs.getOrDefault(p.getUUID(), List.of())) {
            if (run.child != child || id != null && !run.id.equals(id) || model != null && !run.model.equals(model)) continue;
            if (run.terminal != null && run.connected(p)) return run;
        }
        throw new IllegalArgumentException("需要重新接入提交任务的工作站和数据模块");
    }

    static void requireMain(ServerPlayer p, UUID id) {
        if (runs.getOrDefault(p.getUUID(), List.of()).stream().noneMatch(
            v -> !v.child && v.id.equals(id) && v.level == p.serverLevel()))
            throw new IllegalArgumentException("主任务已结束");
        verify(p, id, null, false);
    }

    static Run child(ServerPlayer p, UUID id) {
        checkChip(p, StationChip.ORCHESTRATION);
        var list = runs.getOrDefault(p.getUUID(), List.of());
        return list.stream().filter(v -> v.child && v.id.equals(id) && v.level == p.serverLevel()
            && (clustered(p) ? v.terminal != null && v.connected(p) : v.terminal == null)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("子代理任务已失效"));
    }

    static void end(ServerPlayer p, UUID id) {
        var list = runs.get(p.getUUID());
        if (list == null) return;
        if (list.stream().anyMatch(v -> v.id.equals(id) && !v.child)) {
            leave(p);
            ServerApiService.cancel(p);
            return;
        }
        ServerApiService.cancelChild(p, id);
        list.removeIf(v -> v.id.equals(id));
    }

    static void leave(ServerPlayer p) { runs.remove(p.getUUID()); }
    static void clear() { runs.clear(); }

    static void tick(MinecraftServer server) {
        for (var owner : List.copyOf(runs.keySet())) {
            var p = server.getPlayerList().getPlayer(owner);
            if (p == null) { runs.remove(owner); continue; }
            try {
                if (clustered(p) != (runs.get(owner).getFirst().terminal != null))
                    throw new IllegalArgumentException("工作模式已更改");
                String profile = instance(p);
                for (var run : runs.get(owner)) {
                    verify(p, run.id, run.model, run.child);
                    if (run.child) checkChip(p, StationChip.ORCHESTRATION);
                }
                if (!clustered(p)) { payUnclustered(p, profile, 0); continue; }
                var s = SurvivalAccess.active(p);
                String denial = s.supply(3);
                if (!denial.isEmpty()) throw new IllegalArgumentException(denial);
                var grid = StationGrid.get(p.serverLevel()).network(p.serverLevel(), s);
                int load = used(p.serverLevel(), grid);
                if (load > grid.capacity(false, 0)) throw new IllegalArgumentException("集群供能或可用算力不足");
                grid.capacity(true, load);
            } catch (IllegalArgumentException failure) {
                leave(p);
                ServerApiService.cancel(p);
                var msg = new JsonObject();
                msg.addProperty("action", "station_interrupted");
                msg.addProperty("reason", failure.getMessage());
                if (dev.architectury.networking.NetworkManager.canPlayerReceive(p, Wire.Down.TYPE))
                    dev.architectury.networking.NetworkManager.sendToPlayer(p, new Wire.Down(msg.toString()));
            }
        }
    }

    /** Dedicated Server Status payload when the server IS the Creative Portable Terminal itself. */
    private static JsonObject buildPortablePanel(ServerPlayer p, int tier, String command) {
        if ("promote".equals(command)) {
            throw new IllegalArgumentException("创造便携终端为独立奇点核心，算力无限但不可组网");
        }
        var out = new JsonObject();
        out.addProperty("unitKind", "portable");
        out.addProperty("portable", true);
        out.addProperty("infiniteCapacity", true);
        out.addProperty("canNetwork", false);
        out.addProperty("pos", 0L);
        out.addProperty("coord", "随身便携核心");
        out.addProperty("tier", tier);
        out.addProperty("nearby", false);
        out.addProperty("grade", 3);
        out.addProperty("wireless", true);
        out.addProperty("interfaces", 0);
        out.addProperty("health", "");
        out.addProperty("load", 0);
        out.addProperty("capacity", -1);
        out.addProperty("fe", -1);
        out.addProperty("feMax", -1);
        out.addProperty("feRate", 0);
        out.addProperty("coldMb", -1);
        out.addProperty("hotMb", 0);
        out.addProperty("tankMaxMb", -1);
        out.addProperty("waterRate", 0);
        out.addProperty("droneCount", Math.min(DroneEffects.BUILT_IN_DRONES, SurvivalAccess.settings(p.server).droneLimit));
        out.addProperty("droneMax", -1);
        out.addProperty("droneBatch", 32);
        out.addProperty("effectiveRate", 80);

        var nodes = new JsonArray();
        var n = new JsonObject();
        n.addProperty("pos", 0L);
        n.addProperty("name", "创造便携终端 (自带全部功能 · 无需外接执行器)");
        n.addProperty("grade", 3);
        n.addProperty("online", true);
        n.addProperty("weight", 100);
        n.addProperty("fe", -1);
        n.addProperty("feMax", -1);
        n.addProperty("coldMb", -1);
        n.addProperty("hotMb", 0);
        nodes.add(n);
        out.add("nodes", nodes);

        var chips = new JsonArray();
        var chipMatrix = new JsonArray();
        for (var chip : StationChip.values()) {
            chips.add(chip.id());
            var cm = new JsonObject();
            cm.addProperty("id", chip.id());
            cm.addProperty("capability", chip.capability.name());
            cm.addProperty("host", "SERVER");
            cm.addProperty("itemId", "aibotassist:" + chip.id());
            cm.addProperty("title", chip.title);
            cm.addProperty("installed", true);
            cm.addProperty("slot", -1);
            chipMatrix.add(cm);
        }
        out.add("chips", chips);
        out.add("chipMatrix", chipMatrix);
        out.add("installedModules", new JsonArray());
        out.add("backpackModules", new JsonArray());
        return out;
    }

    private static StationEntity resolveStation(ServerPlayer p, BlockPos explicitPos) {
        var level = p.serverLevel();
        if (explicitPos != null) {
            if (level.hasChunkAt(explicitPos)
                    && level.getBlockState(explicitPos).is(StationBlocks.TERMINAL.get())
                    && level.getBlockEntity(explicitPos) instanceof StationEntity explicit) {
                StationEntity wireless = SurvivalAccess.active(p);
                boolean reachable = p.distanceToSqr(explicitPos.getCenter()) <= 64.0
                    || (wireless != null && wireless.getBlockPos().equals(explicitPos));
                if (!reachable) throw new IllegalArgumentException("请靠近操作终端或携带已配对的无线终端");
                return explicit;
            }
            throw new IllegalArgumentException("目标操作终端不存在或区块未加载");
        }
        StationEntity active = SurvivalAccess.active(p);
        if (active != null) return active;
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos c : BlockPos.betweenClosed(p.blockPosition().offset(-6, -3, -6), p.blockPosition().offset(6, 3, 6))) {
            if (level.getBlockState(c).is(StationBlocks.TERMINAL.get()) && level.getBlockEntity(c) instanceof StationEntity) {
                double d = p.distanceToSqr(c.getCenter());
                if (d < bestDist) { bestDist = d; best = c.immutable(); }
            }
        }
        if (best != null && level.getBlockEntity(best) instanceof StationEntity nearbyStation) {
            SurvivalAccess.bindQuietly(p, nearbyStation);
            return nearbyStation;
        }
        throw new IllegalArgumentException("未连接服务器：请靠近操作终端右击，或携带已配对的无线控制终端");
    }

    private static String serverModuleKind(ItemStack stack) {
        if (stack.is(StationChip.ORCHESTRATION.item())) return "chip";
        return "";
    }

    private static String executorModuleKind(ItemStack stack) {
        if (stack.is(StationBlocks.DRONE.get())) return "drone";
        if (stack.is(StationBlocks.CRAFTING_MODULE.get())) return "crafting_module";
        return StationEntity.isEngineeringTool(stack) ? "tool" : "";
    }

    private static int insertDronesIntoExecutorBays(StationEntity exec, ItemStack stack) {
        int inserted = 0;
        for (StationEntity bay : exec.executorDroneBays()) {
            for (int slot = 0; slot < bay.getContainerSize() && !stack.isEmpty(); slot++) {
                ItemStack cur = bay.getItem(slot);
                if (cur.isEmpty()) {
                    int take = Math.min(stack.getCount(), StationBlocks.DRONE.get().getDefaultMaxStackSize());
                    bay.setItem(slot, stack.split(take));
                    bay.setChanged();
                    inserted += take;
                } else if (cur.is(StationBlocks.DRONE.get()) && cur.getCount() < cur.getMaxStackSize()) {
                    int take = Math.min(stack.getCount(), cur.getMaxStackSize() - cur.getCount());
                    cur.grow(take);
                    stack.shrink(take);
                    bay.setChanged();
                    inserted += take;
                }
            }
        }
        return inserted;
    }

    private static int insertIntoExecutor(ServerPlayer p, StationEntity exec, int invSlot) {
        var inv = p.getInventory();
        if (invSlot < 0 || invSlot >= 36) throw new IllegalArgumentException("无效的背包槽位");
        ItemStack stack = inv.getItem(invSlot);
        if (stack.isEmpty()) return 0;

        if (stack.is(StationBlocks.DRONE.get())) {
            int moved = insertDronesIntoExecutorBays(exec, stack);
            if (moved <= 0) throw new IllegalArgumentException("AI 执行单元无人机机库舱已满或结构尚未成型");
            return moved;
        }
        if (stack.is(StationBlocks.CRAFTING_MODULE.get())) {
            if (!exec.installCraftingModule(stack.copyWithCount(1))) {
                throw new IllegalArgumentException("该 AI 执行单元已安装 3×3 合成扩展模块或槽位已满");
            }
            stack.shrink(1);
            return 1;
        }
        if (StationEntity.isEngineeringTool(stack)) {
            for (int slot = 0; slot < exec.getContainerSize(); slot++) {
                if (exec.getItem(slot).isEmpty()) {
                    exec.setItem(slot, stack.split(1));
                    return 1;
                }
            }
            throw new IllegalArgumentException("执行单元工具舱已满");
        }
        throw new IllegalArgumentException("请在执行单元装入作业工具、蜂群无人机或合成模块");
    }

    private static int autoEquipExecutor(ServerPlayer player, StationEntity exec, String category) {
        var inventory = player.getInventory();
        int moved = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            String kind = executorModuleKind(stack);
            if (kind.isEmpty() || !(category.isEmpty() || category.equals(kind) || category.equals("hardware") && !kind.equals("tool"))) continue;
            if (kind.equals("drone")) {
                moved += insertDronesIntoExecutorBays(exec, stack);
            } else if (kind.equals("crafting_module")) {
                if (exec.installCraftingModule(stack.copyWithCount(1))) {
                    stack.shrink(1);
                    moved++;
                }
            } else {
                var type = TOOL_TAGS.stream().filter(stack::is).findFirst();
                int empty = -1;
                boolean alreadyFitted = false;
                for (int slot = 0; slot < exec.getContainerSize(); slot++) {
                    var installed = exec.getItem(slot);
                    if (installed.isEmpty()) {
                        if (empty < 0) empty = slot;
                    } else if (type.isPresent() ? installed.is(type.get()) : installed.is(stack.getItem())) {
                        alreadyFitted = true;
                        break;
                    }
                }
                if (!alreadyFitted && empty >= 0) {
                    exec.setItem(empty, stack.split(1));
                    moved++;
                }
            }
        }
        if (moved > 0) exec.setChanged();
        return moved;
    }

    /** Both the panel and shift-click use the same physical socket rules. */
    private static int emptyServerSlot(StationEntity rack, ItemStack stack) {
        for (int slot = 0; slot < rack.getContainerSize(); slot++)
            if (rack.getItem(slot).isEmpty() && rack.canPlaceItem(slot, stack)) return slot;
        return -1;
    }

    private static int insertOneServerModule(ServerPlayer player, StationEntity rack, int invSlot) {
        if (invSlot < 0 || invSlot >= 36) throw new IllegalArgumentException("无效的背包槽位");
        var stack = player.getInventory().getItem(invSlot);
        if (stack.isEmpty()) return 0;
        if (serverModuleKind(stack).isEmpty()) throw new IllegalArgumentException("工具请装入执行单元。服务器只接受子代理协同编排芯片。");
        int slot = emptyServerSlot(rack, stack);
        if (slot < 0) throw new IllegalArgumentException("子代理插槽已占用");
        rack.setItem(slot, stack.split(1));
        return 1;
    }

    private static int autoEquipServer(ServerPlayer player, StationEntity rack, String category) {
        int moved = 0;
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            String kind = serverModuleKind(stack);
            if (kind.isEmpty() || !category.isEmpty() && !category.equals(kind)) continue;
            int slot = emptyServerSlot(rack, stack);
            if (slot >= 0) {
                rack.setItem(slot, stack.split(1));
                moved++;
            }
        }
        return moved;
    }

    private static JsonObject buildExecutorPanel(ServerPlayer p, StationEntity exec, int tier, String command, JsonObject args) {
        var level = p.serverLevel();
        BlockPos pos = exec.getBlockPos();
        boolean nearby = p.distanceToSqr(pos.getCenter()) <= 100.0;
        if (!nearby) throw new IllegalArgumentException("请靠近「AI 执行单元」主控台（10格内）查看或管理模块");

        if (command.equals("inventory")) {
            p.openMenu(exec);
            return new JsonObject();
        }
        int equippedDelta = -1;
        if (command.equals("pair_wireless")) {
            if (!exec.wireless()) throw new IllegalArgumentException("请先在「AI 执行单元」顶部后方安装无线控制器");
            StationEntity target = SurvivalAccess.active(p);
            if (target == null || !target.wireless() || target.getBlockPos().distSqr(pos) > 128.0 * 128.0) {
                target = null;
                double bestD = Double.MAX_VALUE;
                for (BlockPos c : BlockPos.betweenClosed(pos.offset(-64, -16, -64), pos.offset(64, 16, 64))) {
                    if (!level.hasChunkAt(c) || !level.getBlockState(c).is(StationBlocks.TERMINAL.get())) continue;
                    if (level.getBlockEntity(c) instanceof StationEntity cand && cand.grade() > 0 && cand.wireless()) {
                        double d = pos.distSqr(c);
                        if (d < bestD) { bestD = d; target = cand; }
                    }
                }
            }
            if (target == null) throw new IllegalArgumentException("附近未找到已安装无线控制器的在线 AI 算力服务器");
            exec.setLinkedServer(target.getBlockPos());
            StationGrid.get(level).updateExecutor(level, exec);
            SurvivalAccess.sync(p, false);
        } else if (command.equals("insert_module")) {
            equippedDelta = insertIntoExecutor(p, exec, args.get("inv_slot").getAsInt());
            exec.setChanged();
            p.getInventory().setChanged();
            SurvivalAccess.sync(p, false);
        } else if (command.equals("remove_module")) {
            int termSlot = args.get("term_slot").getAsInt();
            if (args.has("bay_pos") && !args.get("bay_pos").isJsonNull()) {
                BlockPos bp = BlockPos.of(args.get("bay_pos").getAsLong());
                if (exec.executorDroneBays().stream().anyMatch(b -> b.getBlockPos().equals(bp))
                        && level.getBlockEntity(bp) instanceof StationEntity bay
                        && termSlot >= 0 && termSlot < bay.getContainerSize()) {
                    ItemStack removed = bay.removeItemNoUpdate(termSlot);
                    if (!removed.isEmpty()) {
                        if (!p.getInventory().add(removed)) p.drop(removed, false);
                        bay.setChanged();
                        p.getInventory().setChanged();
                        SurvivalAccess.sync(p, false);
                    }
                }
            } else {
                if (termSlot < 0 || termSlot >= exec.getContainerSize()) throw new IllegalArgumentException("无效的执行单元槽位");
                ItemStack removed = exec.removeItemNoUpdate(termSlot);
                if (!removed.isEmpty()) {
                    if (!p.getInventory().add(removed)) p.drop(removed, false);
                    exec.setChanged();
                    p.getInventory().setChanged();
                    SurvivalAccess.sync(p, false);
                }
            }
        } else if (command.equals("auto_equip")) {
            equippedDelta = autoEquipExecutor(p, exec, args.has("category") ? args.get("category").getAsString() : "");
            if (equippedDelta > 0) {
                p.getInventory().setChanged();
                SurvivalAccess.sync(p, false);
            }
        }

        StationGrid.get(level).updateExecutor(level, exec);
        var linkedServers = StationGrid.get(level).linkedServersForExecutor(level, exec);
        int grade = exec.executorGrade();
        var pPorts = exec.executorPortsOfType(StationBlocks.POWER.get());
        var pCounts = exec.executorCountPorts();
        int sumFe = pPorts.stream().mapToInt(StationEntity::stored).sum();
        int maxFe = pPorts.isEmpty() ? 64000 : pPorts.stream().mapToInt(StationEntity::capacity).sum();
        int drones = grade > 0 ? exec.executorDroneCount() : 0;
        int droneMax = grade > 0 ? exec.executorDroneCapacity() : 288;
        int baseRate = SurvivalAccess.settings(p.server).rate;

        var out = new JsonObject();
        out.addProperty("unitKind", "executor");
        out.addProperty("portable", false);
        out.addProperty("infiniteCapacity", false);
        out.addProperty("canNetwork", true);
        out.addProperty("pos", pos.asLong());
        out.addProperty("coord", pos.toShortString());
        out.addProperty("tier", tier);
        out.addProperty("nearby", nearby);
        out.addProperty("grade", grade);
        out.addProperty("wireless", exec.wireless());
        out.addProperty("interfaces", pCounts.dataInterface());
        out.addProperty("powerPorts", pCounts.power());
        out.addProperty("coolantPorts", 0);
        out.addProperty("exchangePorts", pCounts.exchange());
        out.addProperty("health", exec.executorSupply(false));
        out.addProperty("load", 0);
        out.addProperty("capacity", linkedServers.size());
        out.addProperty("craftingGrid", exec.hasCraftingModule() ? 3 : 2);
        out.addProperty("androidActive", FakePlayerService.activeActor(p.getUUID()) != null);
        out.addProperty("firstServerPos", linkedServers.isEmpty() ? 0L : linkedServers.getFirst().getBlockPos().asLong());
        out.addProperty("firstServerCoord", linkedServers.isEmpty() ? "" : linkedServers.getFirst().getBlockPos().toShortString());

        out.addProperty("droneCount", drones);
        out.addProperty("droneMax", droneMax);
        out.addProperty("droneBatch", drones > 0 ? SurvivalAccess.droneBatchSize(drones) : 0);
        out.addProperty("effectiveRate", drones > 0 ? SurvivalAccess.effectiveRate(baseRate, drones) : 0);

        out.addProperty("fe", sumFe);
        out.addProperty("feMax", maxFe);
        out.addProperty("feRate", WorkstationRules.EXEC_OPERATION_FE);
        out.addProperty("coldMb", 0);
        out.addProperty("hotMb", 0);
        out.addProperty("tankMaxMb", 0);
        out.addProperty("waterRate", 0);
        if (equippedDelta >= 0) out.addProperty("equipped", equippedDelta);

        var nodes = new JsonArray();
        for (var srv : linkedServers) {
            var n = new JsonObject();
            int sg = srv.grade();
            n.addProperty("pos", srv.getBlockPos().asLong());
            n.addProperty("name", srv.getBlockPos().toShortString());
            n.addProperty("grade", sg);
            n.addProperty("online", sg > 0 && srv.power(sg, false).isEmpty());
            n.addProperty("weight", 100);
            n.addProperty("fe", srv.portsOfType(Math.max(1, sg), StationBlocks.POWER.get()).stream().mapToInt(StationEntity::stored).sum());
            n.addProperty("feMax", 64000);
            n.addProperty("coldMb", srv.portsOfType(Math.max(1, sg), StationBlocks.COOLANT.get()).stream().mapToInt(ce -> ce.fluid(false) / 81).sum());
            n.addProperty("hotMb", srv.portsOfType(Math.max(1, sg), StationBlocks.COOLANT.get()).stream().mapToInt(ce -> ce.fluid(true) / 81).sum());
            nodes.add(n);
        }
        out.add("nodes", nodes);

        int tools = 0;
        for (int slot = 0; slot < exec.getContainerSize(); slot++)
            if (StationEntity.isEngineeringTool(exec.getItem(slot))) tools++;
        out.addProperty("toolCount", tools);

        var installed = new JsonArray();
        for (StationEntity bay : exec.executorDroneBays()) {
            for (int slot = 0; slot < bay.getContainerSize(); slot++) {
                ItemStack st = bay.getItem(slot);
                if (!st.is(StationBlocks.DRONE.get())) continue;
                var itemObj = describeModuleStack(st);
                itemObj.addProperty("slot", slot);
                itemObj.addProperty("bayPos", bay.getBlockPos().asLong());
                itemObj.addProperty("zone", "drone");
                installed.add(itemObj);
            }
        }
        for (int slot = 0; slot < exec.getContainerSize(); slot++) {
            ItemStack st = exec.getItem(slot);
            if (st.isEmpty()) continue;
            var itemObj = describeModuleStack(st);
            itemObj.addProperty("slot", slot);
            itemObj.addProperty("zone", executorModuleKind(st));
            installed.add(itemObj);
        }
        out.add("installedModules", installed);

        var backpack = new JsonArray();
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            String kind = executorModuleKind(st);
            if (kind.isEmpty()) continue;
            var itemObj = describeModuleStack(st);
            itemObj.addProperty("invSlot", i);
            itemObj.addProperty("kind", kind);
            backpack.add(itemObj);
        }
        out.add("backpackModules", backpack);
        return out;
    }

    static JsonObject panel(ServerPlayer p, BlockPos explicitPos, String command, JsonObject args) {
        int tier = SurvivalAccess.settings(p.server).tier;
        if (tier == 1 || (tier == 2 && (!command.equals("view") || explicitPos == null))) {
            throw new IllegalArgumentException("模式 1 与模式 2 下无需服务器状态与模块管理");
        }
        boolean requestPortable = explicitPos == null && SurvivalAccess.isPortableSelected(p);
        if (requestPortable) {
            if (tier == 2) throw new IllegalArgumentException("模式 2 无需便携服务器状态管理");
            return buildPortablePanel(p, tier, command);
        }

        var level = p.serverLevel();
        if (tier >= 3 && explicitPos != null && level.hasChunkAt(explicitPos)
                && level.getBlockState(explicitPos).is(StationBlocks.EXECUTION_UNIT.get())
                && level.getBlockEntity(explicitPos) instanceof StationEntity execTarget) {
            return buildExecutorPanel(p, execTarget, tier, command, args);
        }

        StationEntity s;
        try {
            s = resolveStation(p, explicitPos);
        } catch (IllegalArgumentException noPhysical) {
            if (tier >= 3 && SurvivalAccess.hasCreativeTerminal(p)) {
                return buildPortablePanel(p, tier, command);
            }
            throw noPhysical;
        }

        BlockPos pos = s.getBlockPos();
        boolean nearby = p.distanceToSqr(pos.getCenter()) <= 64.0;
        var allLinkedExecs = s.allLinkedExecutorsIncludingOffline();
        if (command.equals("inventory")) {
            if (!nearby) throw new IllegalArgumentException("请靠近操作终端（8格内）打开实体插槽");
            p.openMenu(s);
            return new JsonObject();
        }
        int equippedDelta = -1;
        if (command.equals("insert_module")) {
            if (!nearby) throw new IllegalArgumentException("远程无线仅可查看状态；装入模块请靠近操作终端");
            equippedDelta = insertOneServerModule(p, s, args.get("inv_slot").getAsInt());
            s.setChanged();
            p.getInventory().setChanged();
            SurvivalAccess.sync(p, false);
        } else if (command.equals("remove_module")) {
            if (!nearby) throw new IllegalArgumentException("远程无线仅可查看状态；卸下模块请靠近操作终端");
            int termSlot = args.get("term_slot").getAsInt();
            if (args.has("exec_pos") || args.has("bay_pos")) throw new IllegalArgumentException("请在执行单元管理工具和无人机");
            if (termSlot < 0 || termSlot >= s.getContainerSize()) throw new IllegalArgumentException("无效的终端槽位");
            ItemStack removed = s.removeItemNoUpdate(termSlot);
            if (!removed.isEmpty()) {
                if (!p.getInventory().add(removed)) p.drop(removed, false);
                s.setChanged();
                p.getInventory().setChanged();
                SurvivalAccess.sync(p, false);
            }
        } else if (command.equals("auto_equip")) {
            if (!nearby) throw new IllegalArgumentException("远程无线仅可查看状态；一键装入请靠近操作终端");
            equippedDelta = autoEquipServer(p, s, args.has("category") ? args.get("category").getAsString() : "");
            if (equippedDelta > 0) {
                s.setChanged();
                p.getInventory().setChanged();
                SurvivalAccess.sync(p, false);
            }
        }

        var storage = StationGrid.get(level);
        var grid = storage.network(level, s);
        if (command.equals("promote")) {
            long target = args.get("target").getAsLong();
            var node = grid.members().stream().filter(n -> n.getBlockPos().asLong() == target && n.grade() > 0).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("目标已断开数据连接"));
            node.election = grid.master().election + 1;
            node.setChanged();
            grid = storage.network(level, s);
        }

        int grade = s.grade();
        int scanGrade = Math.max(1, Math.max(grade, s.structuralTier()));
        var onlineExecs = s.linkedExecutors();
        allLinkedExecs = s.allLinkedExecutorsIncludingOffline();
        int drones = grade > 0 ? s.droneCount(grade) : 0;
        int droneMax = grade > 0 ? s.droneCapacity(grade) : 288;
        int baseRate = SurvivalAccess.settings(p.server).rate;

        var pPorts = s.portsOfType(scanGrade, StationBlocks.POWER.get());
        var cPorts = s.portsOfType(scanGrade, StationBlocks.COOLANT.get());
        var pCounts = s.countPorts(scanGrade);
        int sumFe = pPorts.stream().mapToInt(StationEntity::stored).sum();
        int maxFe = pPorts.isEmpty() ? 64000 : pPorts.stream().mapToInt(StationEntity::capacity).sum();
        int sumColdMb = cPorts.stream().mapToInt(ce -> ce.fluid(false) / 81).sum();
        int sumHotMb = cPorts.stream().mapToInt(ce -> ce.fluid(true) / 81).sum();
        int maxTankMb = cPorts.isEmpty() ? 8000 : cPorts.stream().mapToInt(ce -> ce.fluidCapacity() / 81).sum();

        var out = new JsonObject();
        out.addProperty("unitKind", "server");
        out.addProperty("portable", false);
        out.addProperty("infiniteCapacity", false);
        out.addProperty("canNetwork", true);
        out.addProperty("pos", pos.asLong());
        out.addProperty("coord", pos.toShortString());
        out.addProperty("tier", tier);
        out.addProperty("nearby", nearby);
        out.addProperty("grade", grade);
        out.addProperty("wireless", s.wireless());
        out.addProperty("interfaces", pCounts.dataInterface());
        out.addProperty("powerPorts", pCounts.power());
        out.addProperty("coolantPorts", pCounts.coolant());
        out.addProperty("exchangePorts", pCounts.exchange());
        out.addProperty("executorCount", onlineExecs.size());
        out.addProperty("firstExecutorPos", allLinkedExecs.isEmpty() ? 0L : allLinkedExecs.getFirst().getBlockPos().asLong());
        out.addProperty("firstExecutorCoord", allLinkedExecs.isEmpty() ? "" : allLinkedExecs.getFirst().getBlockPos().toShortString());
        out.addProperty("health", s.supply(tier));
        int load = used(level, grid);
        int capacity = grid.capacity(false, 0);
        out.addProperty("load", load);
        out.addProperty("capacity", capacity);
        String model = args.get("model") instanceof JsonPrimitive value && value.isString() ? value.getAsString() : "";
        if (model.length() > 100 || model.chars().anyMatch(Character::isISOControl)) model = "";
        int units = model.isBlank() ? 1 : WorkstationRules.modelLoad(model);
        int demand = tier == 3 ? units : unclusteredDemand(p, instance(p), units);
        out.add("repair", StationRepair.inspect(s, tier, model, Math.max(0, capacity - load), demand, grid.master()));

        out.addProperty("droneCount", drones);
        out.addProperty("droneMax", droneMax);
        out.addProperty("droneBatch", drones > 0 ? SurvivalAccess.droneBatchSize(drones) : 0);
        out.addProperty("effectiveRate", drones > 0 ? SurvivalAccess.effectiveRate(baseRate, drones) : 0);

        out.addProperty("fe", sumFe);
        out.addProperty("feMax", maxFe);
        out.addProperty("feRate", WorkstationRules.energy(Math.max(1, grade)));
        out.addProperty("coldMb", sumColdMb);
        out.addProperty("hotMb", sumHotMb);
        out.addProperty("tankMaxMb", maxTankMb);
        out.addProperty("waterRate", WorkstationRules.waterMb(Math.max(1, grade)));
        if (equippedDelta >= 0) out.addProperty("equipped", equippedDelta);

        var nodes = new JsonArray();
        int onlineIdx = 0;
        for (var node : grid.members()) {
            var n = new JsonObject();
            int ng = node.grade();
            int nScan = Math.max(1, ng);
            var npPorts = node.portsOfType(nScan, StationBlocks.POWER.get());
            var ncPorts = node.portsOfType(nScan, StationBlocks.COOLANT.get());
            boolean nodeOnline = ng > 0 && node.power(ng, false).isEmpty();
            int weight = nodeOnline ? WorkstationRules.weight(onlineIdx++) : 0;
            n.addProperty("pos", node.getBlockPos().asLong());
            n.addProperty("name", node.getBlockPos().toShortString());
            n.addProperty("grade", ng);
            n.addProperty("online", nodeOnline);
            n.addProperty("weight", weight);
            n.addProperty("fe", npPorts.stream().mapToInt(StationEntity::stored).sum());
            n.addProperty("feMax", npPorts.isEmpty() ? 64000 : npPorts.stream().mapToInt(StationEntity::capacity).sum());
            n.addProperty("coldMb", ncPorts.stream().mapToInt(ce -> ce.fluid(false) / 81).sum());
            n.addProperty("hotMb", ncPorts.stream().mapToInt(ce -> ce.fluid(true) / 81).sum());
            nodes.add(n);
        }
        out.add("nodes", nodes);

        var chips = new JsonArray();
        var chipMatrix = new JsonArray();
        for (var chip : StationChip.values()) {
            boolean inst = s.hasLocalChip(chip);
            if (inst) chips.add(chip.id());
            var cm = new JsonObject();
            cm.addProperty("id", chip.id());
            cm.addProperty("capability", chip.capability.name());
            cm.addProperty("host", "SERVER");
            cm.addProperty("itemId", "aibotassist:" + chip.id());
            cm.addProperty("title", chip.title);
            cm.addProperty("installed", inst);
            chipMatrix.add(cm);
        }
        out.add("chips", chips);
        out.add("chipMatrix", chipMatrix);

        var installed = new JsonArray();
        int recoverySlots = 0;
        for (int slot = 0; slot < s.getContainerSize(); slot++) {
            ItemStack st = s.getItem(slot);
            if (st.isEmpty()) continue;
            var itemObj = describeModuleStack(st);
            itemObj.addProperty("slot", slot);
            if (!s.canPlaceItem(slot, st)) {
                recoverySlots++;
                continue;
            }
            itemObj.addProperty("zone", serverModuleKind(st));
            installed.add(itemObj);
        }
        out.addProperty("recoverySlots", recoverySlots);
        out.add("installedModules", installed);

        var backpack = new JsonArray();
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            String kind = serverModuleKind(st);
            if (kind.isEmpty()) continue;
            var itemObj = describeModuleStack(st);
            itemObj.addProperty("invSlot", i);
            itemObj.addProperty("kind", kind);
            backpack.add(itemObj);
        }
        out.add("backpackModules", backpack);
        return out;
    }

    private static JsonObject describeModuleStack(ItemStack st) {
        var o = new JsonObject();
        o.addProperty("id", BuiltInRegistries.ITEM.getKey(st.getItem()).toString());
        o.addProperty("name", st.getHoverName().getString());
        o.addProperty("count", st.getCount());
        o.addProperty("damage", st.getDamageValue());
        o.addProperty("maxDamage", st.getMaxDamage());
        return o;
    }

    static void openPanel(ServerPlayer p, BlockPos pos) {
        try {
            if (p.serverLevel().getBlockState(pos).is(StationBlocks.TERMINAL.get())
                    && p.serverLevel().getBlockEntity(pos) instanceof StationEntity station) {
                SurvivalAccess.bindQuietly(p, station);
            }
            var data = panel(p, pos, "view", new JsonObject());
            data.addProperty("action", "station_panel");
            if (dev.architectury.networking.NetworkManager.canPlayerReceive(p, Wire.Down.TYPE))
                dev.architectury.networking.NetworkManager.sendToPlayer(p, new Wire.Down(data.toString()));
        } catch (IllegalArgumentException error) {
            p.sendSystemMessage(Component.literal(error.getMessage()));
        }
    }
}

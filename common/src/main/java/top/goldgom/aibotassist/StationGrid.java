package top.goldgom.aibotassist;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

/** Per-dimension ticket ownership and physical/wireless links for Servers and AI Execution Units. */
final class StationGrid extends SavedData {
    private static final TicketType<BlockPos> TICKET = TicketType.create("aibotassist_workstation", BlockPos::compareTo);
    private final Set<BlockPos> stations = new HashSet<>();
    private final Set<BlockPos> executors = new HashSet<>();
    private final Set<BlockPos> restoring = new HashSet<>();
    private final Map<BlockPos, List<BlockPos>> ports = new HashMap<>();
    private final Map<BlockPos, Set<BlockPos>> owners = new HashMap<>();
    private final Map<BlockPos, List<BlockPos>> execPorts = new HashMap<>();
    private final Map<BlockPos, Set<BlockPos>> execOwners = new HashMap<>();

    static StationGrid get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(StationGrid::new, (tag, provider) -> {
            var grid = new StationGrid();
            for (long pos : tag.getLongArray("Stations")) grid.stations.add(BlockPos.of(pos));
            for (long pos : tag.getLongArray("Executors")) grid.executors.add(BlockPos.of(pos));
            return grid;
        }, null), "aibotassist_station_chunks");
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLongArray("Stations", stations.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putLongArray("Executors", executors.stream().mapToLong(BlockPos::asLong).toArray());
        return tag;
    }

    static void restore(ServerLevel level) {
        var grid = get(level);
        grid.restoring.addAll(grid.stations);
        grid.restoring.addAll(grid.executors);
        for (var p : grid.stations) level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(p), 2, p);
        for (var p : grid.executors) level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(p), 2, p);
    }

    static void verifyRestored(ServerLevel level) {
        var grid = get(level);
        grid.restoring.removeIf(p -> {
            if (level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) == null) return false;
            var state = level.getBlockState(p);
            if (!state.is(StationBlocks.TERMINAL.get()) && !state.is(StationBlocks.EXECUTION_UNIT.get())) {
                grid.remove(level, p);
                grid.removeExecutor(level, p);
            }
            return true;
        });
    }

    void update(ServerLevel level, StationEntity station) {
        var pos = station.getBlockPos();
        Direction front = StationEntity.frontOf(station.getBlockState());
        for (int x : new int[]{-2, 2}) for (int z : new int[]{0, 3})
            if (!level.hasChunkAt(StationEntity.offset(pos, front, x, 0, z))) return;
        int grade = station.grade();
        if (grade == 0) { remove(level, pos); return; }
        if (stations.add(pos)) {
            level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(pos), 2, pos);
            setDirty();
        }
        List<BlockPos> current = station.interfaces(grade);
        if (current.equals(ports.get(pos))) return;
        forgetPorts(pos);
        ports.put(pos, current);
        for (var p : current) owners.computeIfAbsent(p, ignored -> new HashSet<>()).add(pos);
    }

    void updateExecutor(ServerLevel level, StationEntity exec) {
        var pos = exec.getBlockPos();
        Direction front = StationEntity.frontOf(exec.getBlockState());
        for (int x : new int[]{-2, 2}) for (int z : new int[]{0, 3})
            if (!level.hasChunkAt(StationEntity.offset(pos, front, x, 0, z))) return;
        if (exec.executorGrade() == 0) { removeExecutor(level, pos); return; }
        if (executors.add(pos)) {
            level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(pos), 2, pos);
            setDirty();
        }
        List<BlockPos> current = exec.executorInterfaces();
        if (current.equals(execPorts.get(pos))) return;
        forgetExecPorts(pos);
        execPorts.put(pos, current);
        for (var p : current) execOwners.computeIfAbsent(p, ignored -> new HashSet<>()).add(pos);
    }

    private void forgetPorts(BlockPos pos) {
        var old = ports.remove(pos);
        if (old == null) return;
        for (var p : old) {
            var set = owners.get(p);
            if (set != null && set.remove(pos) && set.isEmpty()) owners.remove(p);
        }
    }

    private void forgetExecPorts(BlockPos pos) {
        var old = execPorts.remove(pos);
        if (old == null) return;
        for (var p : old) {
            var set = execOwners.get(p);
            if (set != null && set.remove(pos) && set.isEmpty()) execOwners.remove(p);
        }
    }

    void remove(ServerLevel level, BlockPos pos) {
        forgetPorts(pos);
        if (stations.remove(pos)) {
            level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(pos), 2, pos);
            setDirty();
        }
    }

    void removeExecutor(ServerLevel level, BlockPos pos) {
        forgetExecPorts(pos);
        if (executors.remove(pos)) {
            level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(pos), 2, pos);
            setDirty();
        }
    }

    private void scanInterfaceOwners(ServerLevel level, BlockPos ifacePos) {
        if (execOwners.containsKey(ifacePos)) return;
        for (BlockPos c : BlockPos.betweenClosed(ifacePos.offset(-4, -4, -4), ifacePos.offset(4, 1, 4))) {
            if (!level.hasChunkAt(c)) continue;
            if (level.getBlockState(c).is(StationBlocks.EXECUTION_UNIT.get())
                    && level.getBlockEntity(c) instanceof StationEntity exec && exec.executorGrade() > 0) {
                updateExecutor(level, exec);
            }
        }
    }

    private void scanServerInterfaceOwners(ServerLevel level, BlockPos ifacePos) {
        if (owners.containsKey(ifacePos)) return;
        for (BlockPos c : BlockPos.betweenClosed(ifacePos.offset(-6, -6, -6), ifacePos.offset(6, 1, 6))) {
            if (!level.hasChunkAt(c)) continue;
            if (level.getBlockState(c).is(StationBlocks.TERMINAL.get())
                    && level.getBlockEntity(c) instanceof StationEntity srv && srv.grade() > 0) {
                update(level, srv);
            }
        }
    }

    List<StationEntity> linkedExecutors(ServerLevel level, StationEntity server) {
        return discoverExecutors(level, server, true);
    }

    private StationEntity wirelessServer(ServerLevel level, StationEntity executor) {
        if (!executor.wireless()) return null;
        var pos=executor.getBlockPos();
        var paired=executor.linkedServer();
        if (paired!=null) {
            if (pos.distSqr(paired)>128.0*128.0 || !level.hasChunkAt(paired)) return null;
            return level.getBlockEntity(paired) instanceof StationEntity rack && rack.grade()>0 && rack.wireless() ? rack : null;
        }
        StationEntity nearest=null;
        double best=64.0*64.0;
        for (var candidate:stations) {
            double distance=pos.distSqr(candidate);
            if (distance>best || !level.hasChunkAt(candidate)) continue;
            if (!(level.getBlockEntity(candidate) instanceof StationEntity rack) || rack.grade()==0 || !rack.wireless()) continue;
            if (distance==best && nearest!=null && candidate.compareTo(nearest.getBlockPos())>=0) continue;
            nearest=rack;
            best=distance;
        }
        return nearest;
    }

    /** Discovers all AI Execution Units linked to the server (or its cluster) via Data Cable or Wireless! */
    List<StationEntity> discoverExecutors(ServerLevel level, StationEntity server, boolean requireReady) {
        Network net = network(level, server);
        List<StationEntity> wirelessServers = new ArrayList<>();
        var queue = new ArrayDeque<BlockPos>();
        for (var member : net.members()) {
            if (member.wireless()) wirelessServers.add(member);
            queue.addAll(ports.getOrDefault(member.getBlockPos(), List.of()));
            // Also allow direct data_link attachment onto operation_terminal itself
            for (Direction d : Direction.values()) {
                BlockPos adj = member.getBlockPos().relative(d);
                if (level.hasChunkAt(adj) && level.getBlockState(adj).is(StationBlocks.DATA_PIPE.get())) {
                    queue.add(adj);
                }
            }
        }

        LinkedHashSet<StationEntity> found = new LinkedHashSet<>();
        Set<BlockPos> visited = new HashSet<>();

        // 1) Wired Data Cable / Data Interface Discovery
        while (!queue.isEmpty()) {
            BlockPos p = queue.removeFirst();
            if (!visited.add(p) || visited.size() > 4096 || !level.hasChunkAt(p)) continue;
            var state = level.getBlockState(p);
            boolean pipe = state.is(StationBlocks.DATA_PIPE.get());
            if (state.is(StationBlocks.INTERFACE.get())) {
                scanInterfaceOwners(level, p);
                for (BlockPos execPos : List.copyOf(execOwners.getOrDefault(p, Set.of()))) {
                    if (level.hasChunkAt(execPos) && level.getBlockEntity(execPos) instanceof StationEntity exec
                            && exec.executorGrade() > 0 && exec.executorInterfaces().contains(p)) {
                        if (!requireReady || exec.executorReady()) found.add(exec);
                    }
                }
            } else if (state.is(StationBlocks.EXECUTION_UNIT.get())
                    && level.getBlockEntity(p) instanceof StationEntity exec && exec.executorGrade() > 0) {
                updateExecutor(level, exec);
                if (!requireReady || exec.executorReady()) found.add(exec);
            }
            for (Direction dir : Direction.values()) {
                BlockPos next = p.relative(dir);
                if (visited.contains(next) || !level.hasChunkAt(next)) continue;
                var ns = level.getBlockState(next);
                if (ns.is(StationBlocks.DATA_PIPE.get())
                        || (pipe && (ns.is(StationBlocks.INTERFACE.get()) || ns.is(StationBlocks.EXECUTION_UNIT.get())))) {
                    queue.add(next);
                }
            }
        }

        // 2) Wireless Transceiver Discovery (explicit pairing up to 128 blocks, or auto-channel within 64 blocks)
        if (!wirelessServers.isEmpty()) {
            for (BlockPos execPos : List.copyOf(executors)) {
                if (!level.hasChunkAt(execPos)) continue;
                if (!(level.getBlockEntity(execPos) instanceof StationEntity exec) || exec.executorGrade() == 0) {
                    removeExecutor(level, execPos);
                    continue;
                }
                if (wirelessServers.contains(wirelessServer(level,exec)) && (!requireReady || exec.executorReady()))
                    found.add(exec);
            }
        }
        return found.stream().sorted(Comparator.comparing(StationEntity::getBlockPos)).toList();
    }

    /** Finds servers connected to a specific AI Execution Unit (for UI telemetry). */
    List<StationEntity> linkedServersForExecutor(ServerLevel level, StationEntity exec) {
        updateExecutor(level, exec);
        if (exec.executorGrade() == 0) return List.of();
        LinkedHashSet<StationEntity> result = new LinkedHashSet<>();

        // Wired check
        var queue = new ArrayDeque<BlockPos>(exec.executorInterfaces());
        for (Direction d : Direction.values()) {
            BlockPos adj = exec.getBlockPos().relative(d);
            if (level.hasChunkAt(adj) && level.getBlockState(adj).is(StationBlocks.DATA_PIPE.get())) queue.add(adj);
        }
        Set<BlockPos> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            BlockPos p = queue.removeFirst();
            if (!visited.add(p) || visited.size() > 4096 || !level.hasChunkAt(p)) continue;
            var state = level.getBlockState(p);
            boolean pipe = state.is(StationBlocks.DATA_PIPE.get());
            if (state.is(StationBlocks.INTERFACE.get())) {
                scanServerInterfaceOwners(level, p);
                for (BlockPos srvPos : List.copyOf(owners.getOrDefault(p, Set.of()))) {
                    if (level.hasChunkAt(srvPos) && level.getBlockEntity(srvPos) instanceof StationEntity srv && srv.grade() > 0) {
                        result.add(srv);
                    }
                }
            } else if (state.is(StationBlocks.TERMINAL.get())
                    && level.getBlockEntity(p) instanceof StationEntity srv && srv.grade() > 0) {
                result.add(srv);
            }
            for (Direction dir : Direction.values()) {
                BlockPos next = p.relative(dir);
                if (visited.contains(next) || !level.hasChunkAt(next)) continue;
                var ns = level.getBlockState(next);
                if (ns.is(StationBlocks.DATA_PIPE.get())
                        || (pipe && (ns.is(StationBlocks.INTERFACE.get()) || ns.is(StationBlocks.TERMINAL.get())))) {
                    queue.add(next);
                }
            }
        }

        // Wireless check
        var wireless=wirelessServer(level,exec);
        if (wireless!=null) result.add(wireless);
        var clusterMembers = new LinkedHashSet<StationEntity>();
        for (var server : result)
            if (!clusterMembers.contains(server)) clusterMembers.addAll(network(level,server).members());
        return List.copyOf(clusterMembers);
    }

    record Network(List<StationEntity> members) {
        StationEntity master() { return members.getFirst(); }
        int capacity(boolean pay, int demand) {
            int sum = 0, online = 0;
            for (var s : members) {
                int grade = s.grade();
                if (grade == 0 || !s.power(grade, 1, false).isEmpty()) {
                    if (s == master()) return 0;
                    continue;
                }
                int weight = WorkstationRules.weight(online++);
                if (weight == 0) break;
                int lo = 1, hi = WorkstationRules.capacity(grade);
                while (lo < hi) {
                    int mid = (lo + hi + 1) / 2;
                    if (s.power(grade, mid, false).isEmpty()) lo = mid; else hi = mid - 1;
                }
                int available = lo * weight / 100;
                if (s != master()) {
                    int ifaceBw = s.interfaces(grade).size() * WorkstationRules.INTERFACE_PORT_MAX_BANDWIDTH;
                    available = Math.min(available, ifaceBw);
                }
                int assigned = Math.min(available, Math.max(0, demand - sum));
                if (pay && assigned > 0) s.consumeLoad(Math.ceilDiv(assigned * 100, weight));
                sum += available;
            }
            return sum;
        }
    }

    Network network(ServerLevel level, StationEntity start) {
        update(level, start);
        var members = new HashSet<StationEntity>();
        members.add(start);
        var queue = new ArrayDeque<BlockPos>(ports.getOrDefault(start.getBlockPos(), List.of()));
        var visited = new HashSet<BlockPos>();
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            if (!visited.add(p)) continue;
            if (!level.hasChunkAt(p)) continue;
            if (visited.size() > 4096) throw new IllegalArgumentException("数据线路超过 4096 个节点，请拆分集群");
            boolean pipe = level.getBlockState(p).is(StationBlocks.DATA_PIPE.get());
            if (!pipe) {
                if (!level.getBlockState(p).is(StationBlocks.INTERFACE.get())) continue;
                scanServerInterfaceOwners(level, p);
                for (var owner : List.copyOf(owners.getOrDefault(p, Set.of()))) {
                    if (level.getBlockEntity(owner) instanceof StationEntity node && node.grade() > 0 && node.interfaces(node.grade()).contains(p) && members.add(node)) {
                        queue.addAll(node.interfaces(node.grade()));
                    }
                }
            }
            for (var dir : Direction.values()) {
                var next = p.relative(dir);
                if (visited.contains(next) || !level.hasChunkAt(next)) continue;
                var state = level.getBlockState(next);
                if (state.is(StationBlocks.DATA_PIPE.get()) || pipe && state.is(StationBlocks.INTERFACE.get())) queue.add(next);
            }
        }
        var order = new ArrayList<>(members);
        order.sort(Comparator.comparingLong((StationEntity s) -> s.election).reversed()
            .thenComparing(StationEntity::getBlockPos));
        var master = order.removeFirst();
        order.sort(Comparator.comparingInt(StationEntity::grade).reversed().thenComparing(StationEntity::getBlockPos));
        order.addFirst(master);
        return new Network(List.copyOf(order));
    }
}

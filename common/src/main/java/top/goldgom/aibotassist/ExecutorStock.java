package top.goldgom.aibotassist;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Server-thread view of input stock connected to the player's selected rack. Never exposes hardware slots. */
public final class ExecutorStock {
    public interface Source {
        Object identity();
        /** Add the plain item types visible through this endpoint. Amounts are checked separately. */
        default void collectTypes(Set<Item> items) {}
        int available(Item item, int limit);
        int extract(Item item, int amount);
        /** Return the amount actually inserted. Do not mutate the offered stack. */
        default int insert(ItemStack offered) { return 0; }
    }

    /** A Create stock ticker promises a delivery. Only the destination buffer can release its actual items. */
    public interface Delivery extends Source {
        StationEntity destination();
        int order(Item item, int amount);
        @Override default int extract(Item item, int amount) { return 0; }
    }

    public static final class InTransit extends IllegalArgumentException {
        public final String address;
        InTransit(StationEntity port) {
            super("create_delivery_pending: " + port.deliveryAddress());
            address=port.deliveryAddress();
        }
        com.google.gson.JsonObject response() {
            var result=new com.google.gson.JsonObject();
            result.addProperty("ok",false);
            result.addProperty("status","waiting_delivery");
            result.addProperty("error","create_delivery_pending");
            result.addProperty("address",address);
            result.addProperty("retry_after_ticks",20);
            return result;
        }
    }

    @FunctionalInterface
    public interface NetworkAdapter {
        Source connect(ServerPlayer owner, StationEntity exchange, BlockEntity neighbour, Direction faceTowardsExchange);
    }

    @FunctionalInterface
    public interface SidedInventory {
        Source find(ServerPlayer owner, BlockPos position, Direction faceTowardsExchange);
    }

    private static final Map<ResourceLocation,NetworkAdapter> adapters = new java.util.concurrent.ConcurrentSkipListMap<>();
    private static final Map<ResourceLocation,NetworkAdapter> builtins = new LinkedHashMap<>();
    private static SidedInventory sidedInventory;

    public static void registerBuiltin(ResourceLocation type, NetworkAdapter adapter) { builtins.put(type, adapter); }
    public static void registerSidedInventory(SidedInventory adapter) { sidedInventory = adapter; }
    /** An adapter can claim a protected/offline endpoint without exposing a generic fallback. */
    public static final Source INACCESSIBLE = new Source() {
        public Object identity() { return this; }
        public int available(Item item, int limit) { return 0; }
        public int extract(Item item, int amount) { return 0; }
    };


    /** Return null for unsupported neighbours, or INACCESSIBLE to deny access through other adapters. */
    public static void register(ResourceLocation type, NetworkAdapter adapter) {
        if (adapters.putIfAbsent(type,Objects.requireNonNull(adapter))!=null)
            throw new IllegalStateException("Duplicate executor network adapter: " + type);
    }

    private final List<StationEntity> ports = new ArrayList<>();
    private final Map<Object,Source> networks = new LinkedHashMap<>();
    private final Map<Item,Integer> counts = new HashMap<>();

    ExecutorStock(ServerPlayer player) {
        this(player, false);
    }
    private ExecutorStock(ServerPlayer player, boolean explicitTransfer) {
        if (!explicitTransfer && (player.isCreative() || SurvivalAccess.hasCreativeTerminal(player))) return;
        var rack=SurvivalAccess.active(player);
        if (rack==null || rack.grade()==0) return;
        for (var executor:rack.linkedExecutors()) {
            for (var port:executor.executorPortsOfType(StationBlocks.EXCHANGE.get())) {
                if (ports.contains(port) || !player.serverLevel().mayInteract(player,port.getBlockPos()) || !port.canOpen(player)) continue;
                ports.add(port);
                var level=player.serverLevel();
                for (var side:Direction.values()) {
                    var pos=port.getBlockPos().relative(side);
                    if (!level.hasChunkAt(pos) || !level.mayInteract(player,pos)) continue;
                    var neighbour=level.getBlockEntity(pos);
                    if (neighbour instanceof StationEntity ||
                            neighbour instanceof net.minecraft.world.level.block.entity.BaseContainerBlockEntity container && !container.canOpen(player)) continue;
                    var face = side.getOpposite();
                    Source source = null;
                    if (neighbour != null) {
                        source = connect(adapters, player, port, neighbour, face);
                        if (source == null) source = connect(builtins, player, port, neighbour, face);
                    }
                    if (source == null && sidedInventory != null) source = sidedInventory.find(player, pos, face);
                    if (source != null && source != INACCESSIBLE) networks.putIfAbsent(source.identity(), source);
                }
            }
        }
        // Old rack-local exchange buffers remain usable by existing builds.
        for (var port:rack.portsOfType(rack.grade(),StationBlocks.EXCHANGE.get()))
            if (!ports.contains(port) && player.serverLevel().mayInteract(player,port.getBlockPos()) && port.canOpen(player)) ports.add(port);
    }

    private static Source connect(Map<ResourceLocation,NetworkAdapter> registry, ServerPlayer owner, StationEntity port,
                                  BlockEntity neighbour, Direction side) {
        for (var adapter : registry.values()) {
            var source = adapter.connect(owner, port, neighbour, side);
            if (source != null) return source;
        }
        return null;
    }

    static void registerOperations() {
        top.goldgom.aibotassist.api.AgentServerExtensions.register("aibotassist", "storage", top.goldgom.aibotassist.api.AgentCapability.CRAFTING,
            "List warehouse items, count stock, withdraw ordinary items into the backpack or deposit from a player slot. Create deliveries may be pending.",
            "{action:list,page?:0..65535} or {action:count|withdraw,item:namespace:path,count?:1..64} or {action:deposit,slot:0..35,count?:1..64}",
            top.goldgom.aibotassist.api.AgentServerExtensions.Access.PLAYER, p -> true, (p, args) -> {
                var stock = new ExecutorStock(p, true);
                var result = AdvancedTools.ok();
                String action = args.get("action").getAsString();
                if (action.equals("list")) {
                    var types = new HashSet<Item>();
                    for (var port : stock.ports) {
                        for (int i = 0; i < port.getContainerSize(); i++) {
                            var stack = port.getItem(i);
                            if (!stack.isEmpty() && stack.getComponentsPatch().isEmpty()) types.add(stack.getItem());
                        }
                    }
                    for (var source : stock.networks.values()) source.collectTypes(types);
                    var registry = net.minecraft.core.registries.BuiltInRegistries.ITEM;
                    int page = ResourceTools.integer(args, "page", 0, 0, 65535);
                    var ids = types.stream().map(registry::getKey).sorted().skip((long)page * 32).limit(33).toList();
                    var amounts = new com.google.gson.JsonObject();
                    for (var id : ids.stream().limit(32).toList()) {
                        int amount = stock.available(registry.get(id));
                        if (amount > 0) amounts.addProperty(id.toString(), amount);
                    }
                    result.add("items", amounts);
                    result.addProperty("has_more", ids.size() > 32);
                } else if (action.equals("count") || action.equals("withdraw")) {
                    var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(args.get("item").getAsString()))
                        .orElseThrow(() -> new IllegalArgumentException("未知物品"));
                    result.addProperty("available_including_in_transit", stock.available(item));
                    if (action.equals("withdraw")) {
                        if (!p.mayBuild() || p.isSpectator()) return AdvancedTools.error("interaction_not_permitted");
                        int wanted = ResourceTools.integer(args, "count", 1, 1, 64);
                        var room = new net.minecraft.world.SimpleContainer(36);
                        for (int i = 0; i < 36; i++) room.setItem(i, p.getInventory().getItem(i).copy());
                        var check = new ItemStack(item, wanted);
                        Salvage.insert(room, 36, check);
                        if (!check.isEmpty()) return AdvancedTools.error("inventory_full");
                        try {
                            for (var stack : claim(p, Map.of(item, wanted), true)) Salvage.insert(p.getInventory(), 36, stack);
                        } catch (InTransit pending) { return pending.response(); }
                        result.addProperty("withdrawn", wanted);
                    }
                } else if (action.equals("deposit") && p.mayBuild() && !p.isSpectator()) {
                    int slot = ResourceTools.integer(args, "slot", -1, 0, 35);
                    if (slot < 0) throw new IllegalArgumentException("需要背包槽位");
                    ItemStack held = p.getInventory().getItem(slot);
                    int requested = Math.min(held.getCount(), ResourceTools.integer(args, "count", held.getCount(), 1, 64));
                    int moved = 0;
                    for (var target : stock.networks.values()) {
                        if (moved == requested) break;
                        int inserted = target.insert(held.copyWithCount(requested - moved));
                        if (inserted < 0 || inserted > requested - moved) throw new IllegalStateException("Invalid warehouse insertion");
                        held.shrink(inserted);
                        moved += inserted;
                    }
                    for (var port : stock.ports) {
                        if (moved == requested) break;
                        ItemStack remainder = held.copyWithCount(requested - moved);
                        Salvage.insert(port, port.getContainerSize(), remainder);
                        int inserted = requested - moved - remainder.getCount();
                        held.shrink(inserted);
                        moved += inserted;
                    }
                    p.getInventory().setChanged();
                    result.addProperty("stored", moved);
                } else throw new IllegalArgumentException("仓储操作无效");
                return result;
            });
    }

    private static int count(StationEntity port,Item item) {
        int n=0;
        for (int i=0;i<port.getContainerSize();i++) {
            var stack=port.getItem(i);
            if (stack.is(item) && stack.getComponentsPatch().isEmpty()) n+=stack.getCount();
        }
        return n;
    }

    int available(Item item) {
        return counts.computeIfAbsent(item,k->{
            int n=0;
            for (var port:ports) n=Math.clamp((long)n+count(port,k)+port.incoming(k),0,LIMIT);
            for (var source:networks.values()) {
                if (n>=LIMIT) break;
                n+=source.available(k,LIMIT-n);
            }
            return Math.min(LIMIT,n);
        });
    }
    private static final int LIMIT=1<<20;

    /** Plan every debit again against live connections; asynchronous shipping precedes synchronous withdrawals. */
    static List<ItemStack> claim(ServerPlayer player,Map<Item,Integer> required) {
        return claim(player, required, false);
    }
    private static List<ItemStack> claim(ServerPlayer player,Map<Item,Integer> required, boolean explicitTransfer) {
        if (required.isEmpty()) return List.of();
        var stock=new ExecutorStock(player, explicitTransfer);
        record Debit(Source source, Item item, int count) {}
        var debits=new ArrayList<Debit>();
        var local=new LinkedHashMap<Item,Integer>();
        var shipments=new ArrayList<Debit>();
        StationEntity awaiting=null;
        for (var entry:required.entrySet()) {
            Item item=entry.getKey();
            int remaining=entry.getValue();
            int n=0;
            for (var port:stock.ports) n+=count(port,item);
            n=Math.min(remaining,n);
            if (n>0) local.put(item,n);
            remaining-=n;
            for (boolean shipping:new boolean[]{false,true}) {
                if (shipping) {
                    for (var port:stock.ports) {
                        int pending=Math.min(remaining,port.incoming(item));
                        if (pending>0) {
                            awaiting=port;
                            remaining-=pending;
                        }
                    }
                }
                for (var source:stock.networks.values()) {
                    if (remaining==0) break;
                    if ((source instanceof Delivery)!=shipping) continue;
                    int take=Math.min(remaining,source.available(item,remaining));
                    if (take>0) (shipping?shipments:debits).add(new Debit(source,item,take));
                    remaining-=take;
                }
            }
            if (remaining!=0) throw new AutoCrafting.Unavailable("executor_stock_changed",item);
        }
        if (!shipments.isEmpty() || awaiting!=null) {
            for (var d:shipments) {
                var delivery=(Delivery)d.source();
                var port=delivery.destination();
                int accepted=delivery.order(d.item(),d.count());
                if (accepted<=0 && awaiting==null) throw new AutoCrafting.Unavailable("create_request_unavailable",d.item());
                if (accepted>0) {
                    port.recordIncoming(d.item(),accepted);
                    awaiting=port;
                }
            }
            throw new InTransit(awaiting);
        }
        var withdrawn=new ArrayList<ItemStack>();
        try {
            for (var entry:local.entrySet()) {
                int needed=entry.getValue();
                for (var port:stock.ports) {
                    for (int i=0;i<port.getContainerSize() && needed>0;i++) {
                        var s=port.getItem(i);
                        if (!s.is(entry.getKey()) || !s.getComponentsPatch().isEmpty()) continue;
                        var taken=port.removeItem(i,needed);
                        needed-=taken.getCount();
                        withdrawn.add(taken);
                    }
                    if (needed==0) break;
                }
                if (needed!=0) throw new AutoCrafting.Unavailable("executor_stock_changed",entry.getKey());
            }
            for (var d:debits) {
                int n=d.source().extract(d.item(),d.count());
                if (n>0) withdrawn.add(new ItemStack(d.item(),n));
                if (n!=d.count()) throw new AutoCrafting.Unavailable("executor_stock_changed",d.item());
            }
            return withdrawn;
        } catch (RuntimeException failure) {
            // AE storage can include one of the local ports via a storage bus. A short read must conserve items.
            for (var stack:withdrawn) {
                for (var port:stock.ports) {
                    Salvage.insert(port,port.getContainerSize(),stack);
                    if (stack.isEmpty()) break;
                }
                if (!stack.isEmpty()) player.getInventory().placeItemBackInInventory(stack);
            }
            throw failure;
        }
    }
}

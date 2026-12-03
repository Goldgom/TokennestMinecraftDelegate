package top.goldgom.aibotassist;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import dev.architectury.event.events.common.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.*;
import net.minecraft.network.protocol.game.*;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.util.Mth;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.*;
import top.goldgom.aibotassist.mixin.LivingEquipmentAccess;

/** Server-thread, owner-bound cybernetic robot actors with smooth flight/turn animation and Execution Unit bay launch. */
public final class FakePlayerService {
    public static final String ROBOT_PROPERTY = "aibotassist_robot";
    public static final String INTERACTION_ACTOR_TAG = "aibotassist_nearby_interaction";
    private static final double CRUISE_SPEED = 0.48;

    private static final class Actor {
        final ServerPlayer owner, player;
        long expires;
        Vec3 movement = Vec3.ZERO;
        int ticks;
        Vec3 navTarget;
        float targetYaw, targetPitch;
        int navTickCounter;
        Item selectedItem = Items.AIR;
        int selectedCount = 1;

        Actor(ServerPlayer owner, ServerPlayer player) {
            this.owner = owner;
            this.player = player;
            this.targetYaw = player.getYRot();
            this.targetPitch = player.getXRot();
            touch();
        }

        void touch() { expires = System.currentTimeMillis() + 600_000; }

        void beginNavigation(Vec3 dest, float yaw, float pitch) {
            this.movement = Vec3.ZERO;
            this.ticks = 0;
            this.targetYaw = yaw;
            this.targetPitch = pitch;
            if (player.position().distanceToSqr(dest) <= 1e-4) {
                this.navTarget = null;
                applyRotation(yaw, pitch);
            } else {
                this.navTarget = dest;
            }
        }

        void applyRotation(float yaw, float pitch) {
            player.setYRot(yaw);
            player.setYHeadRot(yaw);
            player.setYBodyRot(yaw);
            player.setXRot(pitch);
            player.serverLevel().getChunkSource().broadcast(player,
                new ClientboundRotateHeadPacket(player, (byte) Mth.floor(yaw * 256.0F / 360.0F)));
        }

        boolean isMoving() { return ticks > 0 || navTarget != null; }

        int remainingTicks() {
            if (navTarget != null) {
                double dist = player.position().distanceTo(navTarget);
                return Math.max(1, (int) Math.ceil(dist / CRUISE_SPEED));
            }
            return ticks;
        }
    }

    private static final Map<UUID, Actor> actors = new HashMap<>();
    private FakePlayerService() {}

    public static boolean isRobotProfile(GameProfile profile) {
        if (profile == null) return false;
        if (profile.getProperties().containsKey(ROBOT_PROPERTY)) return true;
        String name = profile.getName();
        return name != null && name.startsWith("AI_") && name.length() == 11;
    }

    public static ServerPlayer activeActor(UUID ownerId) {
        Actor a = actors.get(ownerId);
        return a == null ? null : a.player;
    }

    private static StationEntity requireExecutorIfStrict(ServerPlayer owner) {
        if (!SurvivalAccess.strict(owner)) {
            StationEntity st = SurvivalAccess.active(owner);
            if (st != null) {
                var execs = st.linkedExecutors();
                if (!execs.isEmpty()) return execs.getFirst();
            }
            return null;
        }
        StationEntity st = SurvivalAccess.active(owner);
        var execs = st == null ? List.<StationEntity>of() : st.linkedExecutors();
        if (execs.isEmpty()) {
            throw new IllegalArgumentException("选项 3/4 下使用机器人假人需将算力服务器通过无线或数据线连接至在线的「AI 执行单元」（含仿生假人部署舱）");
        }
        return execs.getFirst();
    }

    public static JsonObject handle(ServerPlayer owner, String tool, JsonObject a) {
        if (!AdvancedTools.admin(owner)) return AdvancedTools.error("假人与远程取景需要存档所有者或服务器OP权限");
        try { return tool.equals("capture_fakeplayer") ? capture(owner, a) : control(owner, a); }
        catch (IllegalArgumentException e) { return AdvancedTools.error(e.getMessage()); }
    }

    private static ServerLevel level(ServerPlayer owner, JsonObject a, ServerLevel fallback) {
        if (!a.has("dimension")) return fallback;
        var key = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(a.get("dimension").getAsString()));
        ServerLevel level = owner.server.getLevel(key);
        if (level == null) throw new IllegalArgumentException("维度不存在");
        return level;
    }

    private static void checkPosition(ServerLevel level, BlockPos pos, boolean load) {
        if (!level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos))
            throw new IllegalArgumentException("假人位置超出世界边界或高度");
        if (!level.hasChunkAt(pos)) {
            if (!load) throw new IllegalArgumentException("目标区块未加载；需明确指定load_chunks=true，可能加载或生成区块");
            level.getChunkAt(pos);
        }
    }

    static BlockHitResult visibleHit(ServerPlayer owner, BlockPos pos, Direction face) {
        var level = owner.serverLevel();
        Vec3 eyes = owner.getEyePosition();
        double reach = owner.blockInteractionRange();
        if (eyes.distanceTo(pos.getCenter()) > reach + 1) return null;
        var shape = level.getBlockState(pos).getShape(level, pos, net.minecraft.world.phys.shapes.CollisionContext.of(owner));
        BlockHitResult hit = null;
        for (var box : shape.toAabbs()) {
            Vec3 aim = box.move(pos).getCenter();
            if (face != null) aim = aim.add(face.getStepX() * box.getXsize() * 0.499,
                    face.getStepY() * box.getYsize() * 0.499, face.getStepZ() * box.getZsize() * 0.499);
            var seen = level.clip(new ClipContext(eyes, aim, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, owner));
            if (seen.getType() == HitResult.Type.BLOCK && seen.getBlockPos().equals(pos)
                    && (face == null || seen.getDirection() == face) && eyes.distanceTo(seen.getLocation()) <= reach) {
                hit = seen;
                break;
            }
        }
        return hit;
    }

    static ServerPlayer nearbyActor(ServerPlayer owner) {
        var profile = new GameProfile(owner.getUUID(), "AI_" + owner.getUUID().toString().substring(0, 8));
        profile.getProperties().put(ROBOT_PROPERTY, new Property(ROBOT_PROPERTY, "1"));
        var fake = FakePlayers.create(owner.serverLevel(), profile);
        if (fake.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) {
            fake.discard();
            throw new IllegalArgumentException("survival_actor_unavailable");
        }
        GameType.SURVIVAL.updatePlayerAbilities(fake.getAbilities());
        fake.addTag(INTERACTION_ACTOR_TAG);
        fake.moveTo(owner.getX(), owner.getY(), owner.getZ(), owner.getYRot(), owner.getXRot());
        return fake;
    }

    public static JsonObject interactNearby(ServerPlayer owner, JsonObject args) {
        var level = owner.serverLevel();
        if (owner.isSpectator() || !owner.mayBuild()) return AdvancedTools.error("interaction_not_permitted");
        if (owner.containerMenu != owner.inventoryMenu) return AdvancedTools.error("close_container_before_interacting");
        if (SurvivalAccess.strict(owner)) {
            StationEntity st = SurvivalAccess.active(owner);
            if (st == null || st.linkedExecutors().isEmpty()) {
                return AdvancedTools.error("execution_unit_required");
            }
        }
        BlockPos pos = position(args);
        checkPosition(level, pos, false);
        Direction face = args.has("face") ? Direction.byName(args.get("face").getAsString()) : null;
        if (args.has("face") && face == null) return AdvancedTools.error("invalid_face");
        BlockHitResult hit = visibleHit(owner, pos, face);
        if (hit == null) return AdvancedTools.error("target_not_visible_or_out_of_reach");
        int slot = ResourceTools.integer(args, "slot", -1, 0, 35);
        var inventory = owner.getInventory();
        if (slot >= 0 && inventory.getItem(slot).isEmpty()) return AdvancedTools.error("empty_inventory_slot");
        net.minecraft.world.Container source = inventory;
        if (args.has("executor_tool") || (SurvivalAccess.strict(owner) && slot >= 0 && StationEntity.isEngineeringTool(inventory.getItem(slot)))) {
            if (args.has("executor_tool") && slot >= 0) return AdvancedTools.error("choose_executor_tool_or_inventory_slot");
            var toolId = args.has("executor_tool") ? ResourceLocation.tryParse(args.get("executor_tool").getAsString())
                : BuiltInRegistries.ITEM.getKey(inventory.getItem(slot).getItem());
            slot = -1;
            var rack = SurvivalAccess.active(owner);
            if (rack != null) {
                search: for (var unit : rack.linkedExecutors()) {
                    for (int i = 0; i < unit.getContainerSize(); i++) {
                        ItemStack candidate = unit.getItem(i);
                        if (StationEntity.isEngineeringTool(candidate) && BuiltInRegistries.ITEM.getKey(candidate.getItem()).equals(toolId)) {
                            source = unit;
                            slot = i;
                            break search;
                        }
                    }
                }
            }
            if (slot < 0) return AdvancedTools.error("tool_missing_from_executor");
        }
        if (slot >= 0 && owner.getCooldowns().isOnCooldown(source.getItem(slot).getItem()))
            return AdvancedTools.error("held_item_on_cooldown");

        var fake = nearbyActor(owner);
        try {
            fake.setShiftKeyDown(args.has("sneak") && args.get("sneak").getAsBoolean());
            fake.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, hit.getLocation());
            if (!level.mayInteract(owner, pos) || !level.mayInteract(fake, pos)) return AdvancedTools.error("interaction_not_permitted");
            try (var hand = BorrowedHand.take(owner, fake, slot < 0 ? null : new EquipmentSlot(source, slot), Integer.MAX_VALUE)) {
                var result = fake.gameMode.useItemOn(fake, level, fake.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                if (result.consumesAction()) {
                    DroneEffects.dispatchSingle(owner, pos);
                }
                var reply = result.consumesAction() ? AdvancedTools.ok()
                        : AdvancedTools.error(result == InteractionResult.FAIL ? "interaction_denied" : "interaction_passed");
                reply.addProperty("interaction_result", result.name());
                return reply;
            }
        } finally {
            fake.discard();
        }
    }

    /** A strict-mode actor borrows a physical stack only for the duration of one world interaction. */
    private record EquipmentSlot(Container source, int slot) {
        static EquipmentSlot selected(ServerPlayer owner, Item requested) {
            if (requested == Items.AIR) return null;
            var rack = SurvivalAccess.active(owner);
            if (rack != null) {
                for (var unit : rack.linkedExecutors()) {
                    for (int i = 0; i < unit.getContainerSize(); i++) {
                        var stack = unit.getItem(i);
                        if (stack.is(requested) && StationEntity.isEngineeringTool(stack)) return new EquipmentSlot(unit, i);
                    }
                }
            }
            var inv = owner.getInventory();
            for (int i = 0; i < 36; i++) {
                var stack = inv.getItem(i);
                if (stack.is(requested) && !StationEntity.isEngineeringTool(stack)) return new EquipmentSlot(inv, i);
            }
            throw new IllegalArgumentException("执行单元缺少所选工具，或玩家背包缺少所选材料");
        }

        static EquipmentSlot mining(ServerPlayer owner, net.minecraft.world.level.block.state.BlockState state) {
            var rack = SurvivalAccess.active(owner);
            ItemStack best = rack.miningTool(state);
            var unit = rack.miningToolHost(best);
            if (unit != null) {
                for (int i = 0; i < unit.getContainerSize(); i++)
                    if (unit.getItem(i) == best) return new EquipmentSlot(unit, i);
            }
            throw new IllegalArgumentException("请在已连接的执行单元中装入适合该方块的工具");
        }

        static EquipmentSlot weapon(ServerPlayer owner, Item preferred) {
            EquipmentSlot first = null;
            for (var unit : SurvivalAccess.active(owner).linkedExecutors()) {
                for (int i = 0; i < unit.getContainerSize(); i++) {
                    var stack = unit.getItem(i);
                    if (!(stack.is(net.minecraft.tags.ItemTags.SWORDS) || stack.is(net.minecraft.tags.ItemTags.AXES)
                            || stack.is(Items.MACE) || stack.is(Items.TRIDENT))) continue;
                    if (stack.is(preferred)) return new EquipmentSlot(unit, i);
                    if (first == null) first = new EquipmentSlot(unit, i);
                }
            }
            if (first == null) throw new IllegalArgumentException("请在已连接的执行单元中装入近战武器");
            return first;
        }
    }

    private record BorrowedHand(ServerPlayer owner, ServerPlayer fake, EquipmentSlot from) implements AutoCloseable {
        static BorrowedHand take(ServerPlayer owner, ServerPlayer fake, EquipmentSlot from, int count) {
            if (from != null) {
                var stack = from.source.removeItem(from.slot, count);
                if (stack.isEmpty()) throw new IllegalArgumentException("所选物品已移走");
                fake.setItemInHand(InteractionHand.MAIN_HAND, stack);
                from.source.setChanged();
            }
            return new BorrowedHand(owner, fake, from);
        }

        @Override public void close() {
            if (fake.containerMenu != fake.inventoryMenu) fake.closeContainer();
            var carried = fake.getInventory();
            var rest = carried.getItem(carried.selected);
            if (!rest.isEmpty() && from != null && !(from.source instanceof StationEntity unit && unit.isRemoved())
                    && from.source.canPlaceItem(from.slot, rest)) {
                var existing = from.source.getItem(from.slot);
                if (existing.isEmpty()) {
                    from.source.setItem(from.slot, carried.removeItemNoUpdate(carried.selected));
                } else if (ItemStack.isSameItemSameComponents(rest, existing)) {
                    int n = Math.min(rest.getCount(), Math.max(0, existing.getMaxStackSize() - existing.getCount()));
                    existing.grow(n);
                    rest.shrink(n);
                }
                from.source.setChanged();
            }
            returnActorItems(owner, fake);
        }
    }

    private static void returnActorItems(ServerPlayer owner, ServerPlayer fake) {
        var carried = fake.getInventory();
        if (carried.isEmpty()) return;
        for (int i = 0; i < carried.getContainerSize(); i++) {
            var rest = carried.removeItemNoUpdate(i);
            if (!rest.isEmpty()) owner.getInventory().placeItemBackInInventory(rest);
        }
        owner.getInventory().setChanged();
        owner.inventoryMenu.broadcastChanges();
    }

    private static ServerPlayer make(ServerLevel level, UUID owner, GameType mode) {
        var profile = new GameProfile(UUID.randomUUID(), "AI_" + owner.toString().substring(0, 8));
        profile.getProperties().put(ROBOT_PROPERTY, new Property(ROBOT_PROPERTY, "1"));
        ServerPlayer fake = FakePlayers.create(level, profile);
        if (fake.gameMode.getGameModeForPlayer() != mode) fake.setGameMode(mode);
        mode.updatePlayerAbilities(fake.getAbilities());
        fake.getAbilities().flying = true;
        fake.setNoGravity(true);
        fake.setInvulnerable(true);
        fake.addTag("aibotassist_fakeplayer");
        return fake;
    }

    private static void broadcastSwing(ServerPlayer fake) {
        fake.swing(InteractionHand.MAIN_HAND, true);
        fake.serverLevel().getChunkSource().broadcast(fake, new ClientboundAnimatePacket(fake, 0));
    }

    private static JsonObject control(ServerPlayer owner, JsonObject a) {
        String action = a.get("action").getAsString();
        Actor actor = actors.get(owner.getUUID());
        boolean strict = SurvivalAccess.strict(owner);
        if (actor != null && actor.player.isCreative() == strict) {
            remove(owner.getUUID());
            actor = null;
        }
        if (action.equals("spawn")) {
            if (actor != null) throw new IllegalArgumentException("你已有假人，请使用teleport或remove");
            if (actors.size() >= 8) throw new IllegalArgumentException("全服假人数量已达8个");
            StationEntity exec = requireExecutorIfStrict(owner);
            var spec = RemoteViewSpec.parse(a, owner.getX(), owner.getY(), owner.getZ(), owner.getYRot(), owner.getXRot());
            ServerLevel level = level(owner, a, owner.serverLevel());
            checkPosition(level, BlockPos.containing(spec.x(), spec.y(), spec.z()), spec.loadChunks());

            double spawnX = spec.x(), spawnY = spec.y(), spawnZ = spec.z();
            float spawnYaw = spec.yaw(), spawnPitch = spec.pitch();
            boolean cruiseAfterSpawn = false;
            if (exec != null && exec.getLevel() == level) {
                exec.executorSupply(true);
                BlockPos pad = exec.androidSpawnPos();
                spawnX = pad.getX() + 0.5;
                spawnY = pad.getY();
                spawnZ = pad.getZ() + 0.5;
                spawnYaw = StationEntity.frontOf(exec.getBlockState()).toYRot();
                cruiseAfterSpawn = new Vec3(spawnX, spawnY, spawnZ).distanceToSqr(spec.x(), spec.y(), spec.z()) > 0.25;
            } else if (level == owner.serverLevel()
                    && owner.position().distanceToSqr(spec.x(), spec.y(), spec.z()) > 1.0) {
                spawnX = owner.getX();
                spawnY = owner.getY();
                spawnZ = owner.getZ();
                cruiseAfterSpawn = true;
            }

            ServerPlayer fake = make(level, owner.getUUID(), strict ? GameType.SURVIVAL : GameType.CREATIVE);
            fake.moveTo(spawnX, spawnY, spawnZ, spawnYaw, spawnPitch);
            fake.setYHeadRot(spawnYaw);
            try {
                owner.server.getPlayerList().broadcastAll(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(fake)));
                level.addNewPlayer(fake);
                level.sendParticles(ParticleTypes.END_ROD, spawnX, spawnY + 1.0, spawnZ, 16, 0.28, 0.55, 0.28, 0.04);
                actor = new Actor(owner, fake);
                if (cruiseAfterSpawn) {
                    actor.beginNavigation(new Vec3(spec.x(), spec.y(), spec.z()), spec.yaw(), spec.pitch());
                }
                actors.put(owner.getUUID(), actor);
            } catch (Exception e) {
                fake.discard();
                owner.server.getPlayerList().broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(fake.getUUID())));
                throw e;
            }
        } else if (action.equals("remove")) {
            remove(owner.getUUID());
            return AdvancedTools.ok();
        } else {
            if (actor == null) throw new IllegalArgumentException("尚未创建假人，请先spawn");
            StationEntity exec = requireExecutorIfStrict(owner);
            ServerPlayer fake = actor.player;
            actor.touch();
            switch (action) {
                case "status" -> {}
                case "stop" -> {
                    actor.movement = Vec3.ZERO;
                    actor.ticks = 0;
                    actor.navTarget = null;
                    fake.setSprinting(false);
                    fake.stopUsingItem();
                    fake.setShiftKeyDown(false);
                }
                case "look" -> {
                    var s = RemoteViewSpec.parse(a, fake.getX(), fake.getY(), fake.getZ(), fake.getYRot(), fake.getXRot());
                    actor.targetYaw = s.yaw();
                    actor.targetPitch = s.pitch();
                    actor.applyRotation(s.yaw(), s.pitch());
                }
                case "teleport" -> {
                    // Animated cruise navigation — NEVER instantaneously teleports!
                    var s = RemoteViewSpec.parse(a, fake.getX(), fake.getY(), fake.getZ(), fake.getYRot(), fake.getXRot());
                    if (level(owner, a, fake.serverLevel()) != fake.serverLevel())
                        throw new IllegalArgumentException("跨维度请remove后在目标维度spawn");
                    checkPosition(fake.serverLevel(), BlockPos.containing(s.x(), s.y(), s.z()), s.loadChunks());
                    if (exec != null) exec.executorSupply(true);
                    fake.stopUsingItem();
                    actor.beginNavigation(new Vec3(s.x(), s.y(), s.z()), s.yaw(), s.pitch());
                }
                case "move" -> {
                    Vec3 v = new Vec3(RemoteViewSpec.number(a, "dx", 0), RemoteViewSpec.number(a, "dy", 0), RemoteViewSpec.number(a, "dz", 0));
                    int ticks = a.has("ticks") ? a.get("ticks").getAsBigDecimal().intValueExact() : 20;
                    if (v.length() > 0.4 || ticks < 1 || ticks > 200)
                        throw new IllegalArgumentException("每tick位移长度最多0.4，ticks必须1到200");
                    if (exec != null) exec.executorSupply(true);
                    actor.navTarget = null;
                    actor.movement = v;
                    actor.ticks = ticks;
                }
                case "sneak" -> fake.setShiftKeyDown(a.get("enabled").getAsBoolean());
                case "equip" -> {
                    ResourceLocation id = ResourceLocation.parse(a.get("item").getAsString());
                    if (!BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("物品ID不存在");
                    Item item = BuiltInRegistries.ITEM.get(id);
                    if (item instanceof BlockItem block) BlockPolicy.check(owner, BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString(), false);
                    int count = a.has("count") ? a.get("count").getAsBigDecimal().intValueExact() : 1;
                    if (count < 1 || count > 64) throw new IllegalArgumentException("count必须1到64");
                    fake.stopUsingItem();
                    if (strict) {
                        EquipmentSlot.selected(owner, item);
                        actor.selectedItem = item;
                        actor.selectedCount = count;
                    } else {
                        fake.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item, Math.min(count, item.getDefaultMaxStackSize())));
                    }
                }
                case "use_block", "break" -> {
                    if (actor.isMoving()) throw new IllegalArgumentException("机器人假人正在平滑移动前往目标途中，请先用 status 等待抵达后再操作方块");
                    BlockPos pos = position(a);
                    ServerLevel level = fake.serverLevel();
                    checkPosition(level, pos, false);
                    if (fake.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > 36)
                        throw new IllegalArgumentException("目标必须在假人眼睛6格以内");
                    if (!level.mayInteract(owner, pos) || !level.mayInteract(fake, pos))
                        throw new IllegalArgumentException("出生点或区域保护拒绝操作");
                    Direction face = a.has("face") ? Direction.byName(a.get("face").getAsString()) : null;
                    if (a.has("face") && face == null) throw new IllegalArgumentException("face无效");
                    Vec3 aim = Vec3.atCenterOf(pos);
                    if (face != null) aim = aim.add(Vec3.atLowerCornerOf(face.getNormal()).scale(0.499));
                    BlockHitResult hit = level.clip(new ClipContext(fake.getEyePosition(), aim, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, fake));
                    if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos) || face != null && hit.getDirection() != face)
                        throw new IllegalArgumentException("目标或指定面被方块遮挡，请调整假人位置");
                    face = hit.getDirection();
                    fake.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, hit.getLocation());
                    actor.applyRotation(fake.getYRot(), fake.getXRot());
                    if (exec != null) exec.executorSupply(true);
                    var state = level.getBlockState(pos);
                    EquipmentSlot source = null;
                    if (strict) source = action.equals("break") ? EquipmentSlot.mining(owner, state) : EquipmentSlot.selected(owner, actor.selectedItem);
                    InteractionResult interaction = null;
                    try (var hand = strict ? BorrowedHand.take(owner, fake, source, action.equals("break") ? 1 : actor.selectedCount) : null) {
                        if (action.equals("break")) {
                            BlockPolicy.check(owner, BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), true);
                            if (BlockEvent.BREAK.invoker().breakBlock(level, pos, state, owner, null).isFalse()
                                || BlockEvent.BREAK.invoker().breakBlock(level, pos, state, fake, null).isFalse())
                                throw new IllegalArgumentException("保护模组拒绝假人破坏");
                            var area = new net.minecraft.world.phys.AABB(pos).inflate(0.5);
                            var entities = net.minecraft.world.entity.item.ItemEntity.class;
                            var before = level.getEntitiesOfClass(entities, area).stream().map(Entity::getId).collect(java.util.stream.Collectors.toSet());
                            var be = level.getBlockEntity(pos);
                            var primary = fake.isCreative() && level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOBLOCKDROPS)
                                ? net.minecraft.world.level.block.Block.getDrops(state, level, pos, be, fake, fake.getMainHandItem()) : java.util.List.<ItemStack>of();
                            if (!fake.gameMode.destroyBlock(pos)) throw new IllegalArgumentException("方块未被破坏");
                            var actual = new java.util.ArrayList<ItemStack>();
                            for (var dropped : level.getEntitiesOfClass(entities, area, e -> !before.contains(e.getId()))) {
                                actual.add(dropped.getItem().copy());
                                dropped.discard();
                            }
                            if (!(state.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock && actual.stream().anyMatch(s -> s.is(state.getBlock().asItem()))))
                                actual.addAll(primary);
                            Salvage.collect(owner, actual, fake.isCreative());
                        } else {
                            if (!level.getWorldBorder().isWithinBounds(pos.relative(face)) || !level.mayInteract(owner, pos.relative(face)) || !level.mayInteract(fake, pos.relative(face)))
                                throw new IllegalArgumentException("相邻放置位置受保护");
                            if (fake.getMainHandItem().getItem() instanceof BlockItem block)
                                BlockPolicy.check(owner, BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString(), false);
                            if (InteractionEvent.RIGHT_CLICK_BLOCK.invoker().click(owner, InteractionHand.MAIN_HAND, pos, face).isFalse()
                                || InteractionEvent.RIGHT_CLICK_BLOCK.invoker().click(fake, InteractionHand.MAIN_HAND, pos, face).isFalse())
                                throw new IllegalArgumentException("保护模组拒绝假人交互");
                            interaction = fake.gameMode.useItemOn(fake, level, fake.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                        }
                    }
                    broadcastSwing(fake);
                    if (interaction != null) {
                        JsonObject response = status(actor);
                        response.addProperty("interaction_result", interaction.name());
                        return response;
                    }
                }
                case "attack" -> {
                    if (actor.isMoving()) throw new IllegalArgumentException("机器人假人正在移动途中，请先等待抵达");
                    Entity target = fake.serverLevel().getEntity(a.get("entity_id").getAsInt());
                    if (target == null || target instanceof Player || fake.distanceToSqr(target) > 36 || !fake.hasLineOfSight(target))
                        throw new IllegalArgumentException("只能攻击假人6格内的非玩家实体");
                    if (!fake.serverLevel().mayInteract(owner, target.blockPosition()))
                        throw new IllegalArgumentException("区域保护拒绝操作");
                    if (exec != null) exec.executorSupply(true);
                    fake.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
                    actor.applyRotation(fake.getYRot(), fake.getXRot());
                    try (var hand = strict ? BorrowedHand.take(owner, fake, EquipmentSlot.weapon(owner, actor.selectedItem), 1) : null) {
                        // This weapon is returned before the next tick would apply its attack modifiers.
                        if (strict) ((LivingEquipmentAccess) fake).aibotassist$updateEquipment();
                        fake.attack(target);
                    } finally {
                        if (strict) ((LivingEquipmentAccess) fake).aibotassist$updateEquipment();
                    }
                    broadcastSwing(fake);
                }
                default -> throw new IllegalArgumentException("不支持的假人action");
            }
        }
        return status(actor);
    }

    private static BlockPos position(JsonObject a) {
        return new BlockPos(a.get("x").getAsBigDecimal().intValueExact(), a.get("y").getAsBigDecimal().intValueExact(), a.get("z").getAsBigDecimal().intValueExact());
    }

    private static JsonObject status(Actor actor) {
        JsonObject o = AdvancedTools.ok();
        if (actor.isMoving()) o.addProperty("status", "running");
        ServerPlayer p = actor.player;
        o.addProperty("uuid", p.getUUID().toString());
        o.addProperty("name", p.getGameProfile().getName());
        o.addProperty("skin", "aibotassist:textures/entity/ai_robot.png");
        o.addProperty("dimension", p.level().dimension().location().toString());
        o.addProperty("x", p.getX());
        o.addProperty("y", p.getY());
        o.addProperty("z", p.getZ());
        o.addProperty("eye_y", p.getEyeY());
        o.addProperty("yaw", p.getYRot());
        o.addProperty("pitch", p.getXRot());
        o.addProperty("moving", actor.isMoving());
        o.addProperty("remaining_ticks", actor.remainingTicks());
        if (actor.navTarget != null) {
            o.addProperty("target_x", actor.navTarget.x);
            o.addProperty("target_y", actor.navTarget.y);
            o.addProperty("target_z", actor.navTarget.z);
        }
        o.addProperty("mode", p.gameMode.getGameModeForPlayer().getName());
        if (!p.isCreative()) o.addProperty("selected_item", BuiltInRegistries.ITEM.getKey(actor.selectedItem).toString());
        o.addProperty("held_item", BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString());
        o.addProperty("note", "Cybernetic robot actor. All movement (including teleport) is smooth tick-driven flight without instant blinking; wait until moving=false before interacting.");
        return o;
    }

    private static JsonObject capture(ServerPlayer owner, JsonObject a) {
        Actor actor = actors.get(owner.getUUID());
        ServerPlayer source = actor == null ? owner : actor.player;
        if (actor != null) actor.touch();
        if (a.has("dimension") && !a.has("x")) throw new IllegalArgumentException("跨维度取景需要完整x/y/z眼睛坐标");
        var spec = RemoteViewSpec.parse(a, source.getX(), source.getEyeY(), source.getZ(), source.getYRot(), source.getXRot());
        ServerLevel level = level(owner, a, source.serverLevel());
        ServerPlayer camera = make(level, owner.getUUID(), GameType.CREATIVE);
        camera.moveTo(spec.x(), spec.y() - camera.getEyeHeight(), spec.z(), spec.yaw(), spec.pitch());
        try { return RemoteSceneSnapshot.capture(level, camera, spec); } finally { camera.discard(); }
    }

    private static float lerpAngle(float current, float target, float maxStep) {
        float diff = Mth.wrapDegrees(target - current);
        return current + Mth.clamp(diff, -maxStep, maxStep);
    }

    private static void stepNavigation(Actor a) {
        ServerPlayer p = a.player;
        ServerLevel level = p.serverLevel();
        Vec3 cur = p.position();
        Vec3 diff = a.navTarget.subtract(cur);
        double dist = diff.length();
        if (dist <= 0.04) {
            p.moveTo(a.navTarget.x, a.navTarget.y, a.navTarget.z, a.targetYaw, a.targetPitch);
            a.applyRotation(a.targetYaw, a.targetPitch);
            p.setSprinting(false);
            p.setDeltaMovement(Vec3.ZERO);
            level.getChunkSource().broadcast(p, new ClientboundTeleportEntityPacket(p));
            a.navTarget = null;
            return;
        }
        double speed = dist < 1.6 ? Math.max(0.12, dist * 0.35) : CRUISE_SPEED;
        Vec3 step = dist <= speed ? diff : diff.scale(speed / dist);
        Vec3 next = cur.add(step);
        BlockPos at = BlockPos.containing(next);
        if (!level.hasChunkAt(at) || !level.getWorldBorder().isWithinBounds(at) || level.isOutsideBuildHeight(at)) {
            a.navTarget = null;
            p.setSprinting(false);
            return;
        }
        float desiredYaw = step.horizontalDistanceSqr() > 1e-4
            ? (float) (Mth.atan2(step.z, step.x) * (180.0 / Math.PI)) - 90.0F
            : a.targetYaw;
        float desiredPitch = dist > 0.5
            ? (float) Math.clamp(-Mth.atan2(step.y, Math.max(0.05, step.horizontalDistance())) * (180.0 / Math.PI), -40.0, 40.0)
            : a.targetPitch;
        float nextYaw = lerpAngle(p.getYRot(), desiredYaw, 24.0F);
        float nextPitch = Mth.clamp(p.getXRot() + Mth.clamp(desiredPitch - p.getXRot(), -16.0F, 16.0F), -85.0F, 85.0F);

        Vec3 before = p.position();
        p.move(MoverType.SELF, step);
        // If mid-air foliage/edge clipped aerial flight while cruising to a valid target, glide cleanly along trajectory
        if (p.position().distanceToSqr(before) < step.lengthSqr() * 0.25 && level.noCollision(p, p.getBoundingBox().move(next.subtract(p.position())))) {
            p.setPos(next.x, next.y, next.z);
        } else if (p.position().distanceToSqr(before) < 1e-4 && dist > 0.6) {
            // Slight upward hover clearance over low ground obstacles
            Vec3 lift = new Vec3(step.x * 0.5, 0.36, step.z * 0.5);
            p.move(MoverType.SELF, lift);
        }
        p.setSprinting(speed > 0.28);
        p.setDeltaMovement(step);
        a.applyRotation(nextYaw, nextPitch);
        p.hasImpulse = true;
        if ((++a.navTickCounter & 1) == 0) {
            level.sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 0.12, p.getZ(), 1, 0.08, 0.03, 0.08, 0.005);
        }
    }

    public static void tick(MinecraftServer server) {
        for (var entry : new ArrayList<>(actors.entrySet())) {
            Actor a = entry.getValue();
            boolean strictMissingExec = SurvivalAccess.strict(a.owner)
                && (SurvivalAccess.active(a.owner) == null || SurvivalAccess.active(a.owner).linkedExecutors().isEmpty());
            if (a.player.isRemoved() || server.getPlayerList().getPlayer(entry.getKey()) != a.owner
                    || !AdvancedTools.admin(a.owner) || !SurvivalAccess.denial(a.owner).isEmpty()
                    || a.player.isCreative() == SurvivalAccess.strict(a.owner) || strictMissingExec || System.currentTimeMillis() > a.expires) {
                remove(entry.getKey());
                continue;
            }
            try {
                a.player.doTick();
                if (!a.player.isCreative()) returnActorItems(a.owner, a.player);
                if (a.navTarget != null) {
                    stepNavigation(a);
                } else if (a.ticks > 0) {
                    Vec3 next = a.player.position().add(a.movement);
                    BlockPos at = BlockPos.containing(next);
                    if (a.player.serverLevel().hasChunkAt(at)
                            && a.player.serverLevel().getWorldBorder().isWithinBounds(at)
                            && !a.player.serverLevel().isOutsideBuildHeight(at)) {
                        if (a.movement.horizontalDistanceSqr() > 1e-4) {
                            float moveYaw = (float) (Mth.atan2(a.movement.z, a.movement.x) * (180.0 / Math.PI)) - 90.0F;
                            a.applyRotation(lerpAngle(a.player.getYRot(), moveYaw, 22.0F), a.player.getXRot());
                        }
                        a.player.setSprinting(a.movement.length() > 0.22);
                        a.player.move(MoverType.SELF, a.movement);
                        a.player.setDeltaMovement(a.movement);
                        a.player.hasImpulse = true;
                        if ((++a.navTickCounter & 1) == 0) {
                            a.player.serverLevel().sendParticles(ParticleTypes.END_ROD,
                                a.player.getX(), a.player.getY() + 0.12, a.player.getZ(), 1, 0.06, 0.02, 0.06, 0.004);
                        }
                        a.ticks--;
                        if (a.ticks == 0) {
                            a.player.setSprinting(false);
                            a.player.setDeltaMovement(Vec3.ZERO);
                        }
                    } else {
                        a.ticks = 0;
                        a.player.setSprinting(false);
                    }
                } else {
                    a.player.setDeltaMovement(Vec3.ZERO);
                }
            } catch (Exception e) {
                remove(entry.getKey());
            }
        }
    }

    public static void sendProfiles(ServerPlayer player) {
        if (!actors.isEmpty()) {
            player.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(
                actors.values().stream().map(a -> a.player).toList()));
        }
    }

    public static void remove(UUID owner) {
        Actor a = actors.remove(owner);
        if (a == null) return;
        a.player.stopUsingItem();
        if (a.player.isCreative()) a.player.getInventory().clearContent();
        else returnActorItems(a.owner, a.player);
        a.player.serverLevel().removePlayerImmediately(a.player, Entity.RemovalReason.DISCARDED);
        a.owner.server.getPlayerList().broadcastAll(new ClientboundPlayerInfoRemovePacket(List.of(a.player.getUUID())));
    }

    public static void clear() {
        for (UUID id : new ArrayList<>(actors.keySet())) remove(id);
    }
}

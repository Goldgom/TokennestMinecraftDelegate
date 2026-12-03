package top.goldgom.aibotassist;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.saveddata.SavedData;

/** Save-wide ownership also covers unloaded racks and other dimensions. */
final class StationDataIds extends SavedData {
    private final Map<UUID,String> installed = new HashMap<>();
    private static final String ID = "AIBotDataId";
    static UUID itemId(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (data.hasUUID(ID)) return data.getUUID(ID);
        UUID id = UUID.randomUUID();
        stamp(stack,id);
        return id;
    }
    static void stamp(ItemStack stack, UUID id) {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag -> tag.putUUID(ID,id));
    }
    static StationDataIds get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(new Factory<>(StationDataIds::new,(tag, registries) -> {
            var ids = new StationDataIds();
            for (String key : tag.getAllKeys()) ids.installed.put(UUID.fromString(key),tag.getString(key));
            return ids;
        }, null),"aibotassist_data_modules");
    }
    UUID claim(ServerLevel level, BlockPos pos, UUID requested) {
        String owner = level.dimension().location()+"/"+pos.asLong();
        UUID id = requested == null ? UUID.randomUUID() : requested;
        while (installed.containsKey(id) && !owner.equals(installed.get(id))) id = UUID.randomUUID();
        if (installed.putIfAbsent(id,owner) == null) setDirty();
        return id;
    }
    void release(ServerLevel level, BlockPos pos, UUID id) {
        if (installed.remove(id,level.dimension().location()+"/"+pos.asLong())) setDirty();
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        installed.forEach((id,owner) -> tag.putString(id.toString(),owner));
        return tag;
    }
}

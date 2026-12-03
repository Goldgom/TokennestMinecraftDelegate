package top.goldgom.aibotassist;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

final class HotWaterCoolingData extends SavedData {
    private static final String DATA_NAME = "aibotassist_hot_water";
    private static final String KEY_SOURCE_POS = "SourcePos";
    private static final String KEY_SOURCE_PROGRESS = "SourceProgress";
    private static final String KEY_CAULDRON_POS = "CauldronPos";
    private static final String KEY_CAULDRON_PROGRESS = "CauldronProgress";

    private static final Factory<HotWaterCoolingData> FACTORY = new Factory<>(
        HotWaterCoolingData::new,
        HotWaterCoolingData::load,
        null
    );

    private final Long2IntMap sourceProgress = new Long2IntOpenHashMap();
    private final Long2IntMap cauldronProgress = new Long2IntOpenHashMap();

    HotWaterCoolingData() {
        sourceProgress.defaultReturnValue(-1);
        cauldronProgress.defaultReturnValue(-1);
    }

    static HotWaterCoolingData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    private static HotWaterCoolingData load(CompoundTag tag, HolderLookup.Provider registries) {
        HotWaterCoolingData data = new HotWaterCoolingData();
        readMap(tag, KEY_SOURCE_POS, KEY_SOURCE_PROGRESS, data.sourceProgress);
        readMap(tag, KEY_CAULDRON_POS, KEY_CAULDRON_PROGRESS, data.cauldronProgress);
        return data;
    }

    private static void readMap(CompoundTag tag, String posKey, String valKey, Long2IntMap target) {
        long[] positions = tag.getLongArray(posKey);
        int[] values = tag.getIntArray(valKey);
        int count = Math.min(positions.length, values.length);
        for (int i = 0; i < count; i++) {
            target.put(positions[i], Math.clamp(values[i], 0, HotWaterCooling.MAX_PROGRESS));
        }
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        writeMap(tag, KEY_SOURCE_POS, KEY_SOURCE_PROGRESS, sourceProgress);
        writeMap(tag, KEY_CAULDRON_POS, KEY_CAULDRON_PROGRESS, cauldronProgress);
        return tag;
    }

    private static void writeMap(CompoundTag tag, String posKey, String valKey, Long2IntMap map) {
        int size = map.size();
        long[] positions = new long[size];
        int[] values = new int[size];
        int i = 0;
        for (var entry : map.long2IntEntrySet()) {
            positions[i] = entry.getLongKey();
            values[i] = entry.getIntValue();
            i++;
        }
        tag.putLongArray(posKey, positions);
        tag.putIntArray(valKey, values);
    }

    boolean isEmpty() {
        return sourceProgress.isEmpty() && cauldronProgress.isEmpty();
    }

    long[] sourceKeys() {
        return sourceProgress.keySet().toLongArray();
    }

    long[] cauldronKeys() {
        return cauldronProgress.keySet().toLongArray();
    }

    int getSource(long pos) {
        return sourceProgress.get(pos);
    }

    void setSource(long pos, int progress) {
        int clamped = Math.clamp(progress, 0, HotWaterCooling.MAX_PROGRESS);
        if (sourceProgress.get(pos) != clamped) {
            sourceProgress.put(pos, clamped);
            setDirty();
        }
    }

    void removeSource(long pos) {
        if (sourceProgress.remove(pos) != -1) {
            setDirty();
        }
    }

    int getCauldron(long pos) {
        return cauldronProgress.get(pos);
    }

    void setCauldron(long pos, int progress) {
        int clamped = Math.clamp(progress, 0, HotWaterCooling.MAX_PROGRESS);
        if (cauldronProgress.get(pos) != clamped) {
            cauldronProgress.put(pos, clamped);
            setDirty();
        }
    }

    void removeCauldron(long pos) {
        if (cauldronProgress.remove(pos) != -1) {
            setDirty();
        }
    }
}

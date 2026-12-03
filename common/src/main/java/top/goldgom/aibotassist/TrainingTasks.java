package top.goldgom.aibotassist;

import net.minecraft.server.level.ServerPlayer;

/**
 * Compatibility shell for older KubeJS scripts and saved mixin hooks.
 * Model data cards were removed from the game, so training events are ignored.
 */
@Deprecated(forRemoval = false)
public final class TrainingTasks {
    private TrainingTasks() {}

    static void register() {
        // Retained as a no-op for older packs that still call this entry point.
    }

    public static void record(ServerPlayer player, String event, String target) {
        // Model training is no longer part of any AI game mode.
    }

    static void bind(ServerPlayer player, String target) {
        throw new IllegalArgumentException("游戏已移除大模型数据卡和训练流程");
    }

    static String model(net.minecraft.world.item.ItemStack stack) {
        return "";
    }
}

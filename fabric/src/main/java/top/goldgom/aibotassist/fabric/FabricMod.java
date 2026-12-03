package top.goldgom.aibotassist.fabric;
public final class FabricMod implements net.fabricmc.api.ModInitializer {
 public void onInitialize() { top.goldgom.aibotassist.AIBotAssist.init(); top.goldgom.aibotassist.HotWater.setup(); StationPorts.register(); SidedExecutorStorage.register(); }
}

package top.goldgom.aibotassist.neoforge;

import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.fluids.FluidInteractionRegistry;
import top.goldgom.aibotassist.HotWater;

@net.neoforged.fml.common.Mod("aibotassist")
public final class NeoForgeMod {
 public NeoForgeMod(net.neoforged.bus.api.IEventBus bus) {
  var fluidTypes = net.neoforged.neoforge.registries.DeferredRegister.create(
      net.neoforged.neoforge.registries.NeoForgeRegistries.Keys.FLUID_TYPES, "aibotassist");
  fluidTypes.register("hot_water", () -> HotWater.SOURCE.get().getFluidType());
  fluidTypes.register(bus);
  bus.addListener(StationPorts::register);
  bus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent e) -> e.enqueueWork(() -> {
      SidedExecutorStorage.register();
      if (net.neoforged.fml.ModList.get().isLoaded("mekanism")) MekExecutorStock.register();
      if (net.neoforged.fml.ModList.get().isLoaded("ae2")) MeExecutorStock.register();
      if (net.neoforged.fml.ModList.get().isLoaded("create")) CreateExecutorStock.register();
  }));
  bus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent e) -> e.enqueueWork(() -> {
      HotWater.setup();
      FluidInteractionRegistry.addInteraction(net.neoforged.neoforge.common.NeoForgeMod.LAVA_TYPE.value(),
          new FluidInteractionRegistry.InteractionInformation(HotWater.SOURCE.get().getFluidType(),
              lava -> (lava.isSource() ? Blocks.OBSIDIAN : Blocks.COBBLESTONE).defaultBlockState()));
  }));
  top.goldgom.aibotassist.AIBotAssist.init();
  if (dev.architectury.platform.Platform.getEnvironment() == dev.architectury.utils.Env.CLIENT) ClientInit.init();
 }
 private static final class ClientInit { static void init() { top.goldgom.aibotassist.client.ClientMod.init(); } }
}

package top.goldgom.aibotassist.coolingtest;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import top.goldgom.aibotassist.test.MapClientScenario;

@EventBusSubscriber(modid="aibotassist_cooling_test",value=Dist.CLIENT)
public final class MapClientSmoke {
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) throws Exception {
        MapClientScenario.tick();
    }
}

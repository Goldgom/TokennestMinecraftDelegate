package top.goldgom.aibotassist;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import top.goldgom.aibotassist.test.MapClientScenario;

public final class FabricMapClientSmoke implements ClientModInitializer {
    public void onInitializeClient(){
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            try {MapClientScenario.tick();}
            catch(Exception e){throw new IllegalStateException("Map client regression",e);}
        });
    }
}

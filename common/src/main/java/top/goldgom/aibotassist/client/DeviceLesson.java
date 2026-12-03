package top.goldgom.aibotassist.client;

import java.util.List;
import net.minecraft.network.chat.Component;
import top.goldgom.aibotassist.UtilityDevice;
import static top.goldgom.aibotassist.client.GuideSpec.*;

public final class DeviceLesson {
    public static List<Step> steps(UtilityDevice device) {
        Cell generator=at("thermal_generator",2,1,"north"), power=at("energy_input",4,1,"west");
        Cell cable=at("energy_pipe",3,1,"east"), port=at("cooling_port",4,2,"west");
        Cell extractor=at("water_extractor",2,2,"east"), pipe=at("fluid_pipe",3,2,"east");
        Cell spring=at("minecraft:water",2,1,"");
        return switch (device) {
            case GENERATOR -> List.of(step(device,1,generator),step(device,2,cable,power),step(device,3));
            case ENERGY_PIPE -> List.of(step(device,1,generator,power),step(device,2,cable),step(device,3));
            case EXTRACTOR -> List.of(step(device,1,spring,extractor),step(device,2,pipe,port),step(device,3));
            case FLUID_PIPE -> List.of(step(device,1,spring,extractor,port),step(device,2,pipe),step(device,3));
            case PUMP -> List.of(step(device,1,at("cooling_port",2,1,"east")),
                step(device,2,at("water_pump",3,1,"east"),at("minecraft:stone",4,0,"")),
                step(device,3,at("aibotassist:hot_water",4,1,"")));
            case ITEM_PIPE -> List.of(step(device,1,at("minecraft:chest",2,1,"north"),at("item_exchange",4,1,"west")),
                step(device,2,at("item_pipe",3,1,"east")),step(device,3));
        };
    }
    private static Cell at(String id,int x,int y,String facing) {
        return new Cell(id.contains(":") ? id : "aibotassist:"+id,x,y,3,facing);
    }
    private static Step step(UtilityDevice device,int index,Cell... cells) {
        return new Step(Component.translatable("aibotassist.ponder."+device.path+".text_"+index).getString(),List.of(cells));
    }
    private DeviceLesson() {}
}

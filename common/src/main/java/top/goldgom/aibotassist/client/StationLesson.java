package top.goldgom.aibotassist.client;

import java.util.List;
import net.minecraft.network.chat.Component;
import static top.goldgom.aibotassist.client.GuideSpec.*;

public final class StationLesson {
    public static List<Step> steps() {
        return List.of(
            // Step 1: 5x4 Cruciform Base (y=1): Recessed Console, Lateral Outriggers, Power/Exchange & Memory Vaults
            step(0,
                cell("ascend_compute", 4, 1, 1, "north"),
                cell("operation_terminal", 3, 1, 1, "north"),
                cell("ascend_compute", 2, 1, 1, "north"),
                cell("item_exchange", 5, 1, 2, "east"),
                cell("server_casing", 4, 1, 2, ""),
                cell("memory_vault", 3, 1, 2, ""),
                cell("server_casing", 2, 1, 2, ""),
                cell("energy_input", 1, 1, 2, "west"),
                cell("cooling_column", 5, 1, 3, ""),
                cell("memory_vault", 4, 1, 3, ""),
                cell("neural_bus", 3, 1, 3, ""),
                cell("memory_vault", 2, 1, 3, ""),
                cell("cooling_column", 1, 1, 3, ""),
                cell("server_casing", 4, 1, 4, ""),
                cell("ascend_compute", 3, 1, 4, "south"),
                cell("server_casing", 2, 1, 4, "")),
            // Step 2: Twin-Core Panoramic Chamber & Finned Outriggers (y=2)
            step(1,
                cell("cooling_column", 4, 2, 1, ""),
                cell("server_glass", 3, 2, 1, ""),
                cell("cooling_column", 2, 2, 1, ""),
                cell("cooling_column", 5, 2, 2, ""),
                cell("server_glass", 4, 2, 2, ""),
                cell("matrix_core", 3, 2, 2, ""),
                cell("server_glass", 2, 2, 2, ""),
                cell("cooling_column", 1, 2, 2, ""),
                cell("server_casing", 5, 2, 3, ""),
                cell("ascend_compute", 4, 2, 3, "east"),
                cell("matrix_core", 3, 2, 3, ""),
                cell("ascend_compute", 2, 2, 3, "west"),
                cell("cooling_port", 1, 2, 3, "west"),
                cell("cooling_column", 4, 2, 4, ""),
                cell("server_glass", 3, 2, 4, ""),
                cell("cooling_column", 2, 2, 4, "")),
            // Step 3: Stepped Neural Bridge & Twin Dorsal Spire Crown (y=3..4) -> Forms Giant Megastructure!
            step(2,
                cell("neural_bus", 4, 3, 1, ""),
                cell("power_management", 3, 3, 1, "north"),
                cell("neural_bus", 2, 3, 1, ""),
                cell("data_module", 4, 3, 2, "east"),
                cell("server_glass", 3, 3, 2, ""),
                cell("server_casing", 2, 3, 2, ""),
                cell("server_casing", 4, 3, 3, ""),
                cell("neural_bus", 3, 3, 3, ""),
                cell("server_casing", 2, 3, 3, ""),
                cell("cryo_condenser", 3, 3, 4, ""),
                cell("cooling_column", 4, 4, 2, ""),
                cell("cooling_column", 2, 4, 2, ""),
                cell("cryo_condenser", 3, 4, 3, "")),
            step(3),
            step(4),
            step(5, cell("wireless_controller", 3, 4, 2, "")),
            step(6)
        );
    }

    public static List<Step> executorSteps() {
        return List.of(
            // Step 1: 5x4 Wide Mecha Claws, Logistics Pods & 4-Bay Forked Hangar Deck (y=1)
            execStep(0,
                cell("servo_actuator", 5, 1, 1, "north"),
                cell("actuator_casing", 4, 1, 1, ""),
                cell("execution_unit", 3, 1, 1, "north"),
                cell("actuator_casing", 2, 1, 1, ""),
                cell("servo_actuator", 1, 1, 1, "north"),
                cell("item_exchange", 5, 1, 2, "east"),
                cell("actuator_casing", 4, 1, 2, ""),
                cell("actuator_casing", 3, 1, 2, ""),
                cell("actuator_casing", 2, 1, 2, ""),
                cell("energy_input", 1, 1, 2, "west"),
                cell("drone_bay", 5, 1, 3, "east"),
                cell("actuator_casing", 4, 1, 3, ""),
                cell("actuator_casing", 3, 1, 3, ""),
                cell("actuator_casing", 2, 1, 3, ""),
                cell("drone_bay", 1, 1, 3, "west"),
                cell("drone_bay", 4, 1, 4, "south"),
                cell("actuator_casing", 3, 1, 4, ""),
                cell("drone_bay", 2, 1, 4, "south")),
            // Step 2: Upper Servo Arms, Panoramic Android Avatar Bay & Forked Pylons (y=2)
            execStep(1,
                cell("servo_actuator", 4, 2, 1, "north"),
                cell("actuator_glass", 3, 2, 1, ""),
                cell("servo_actuator", 2, 2, 1, "north"),
                cell("actuator_casing", 5, 2, 2, ""),
                cell("actuator_glass", 4, 2, 2, ""),
                cell("android_bay", 3, 2, 2, ""),
                cell("actuator_glass", 2, 2, 2, ""),
                cell("actuator_casing", 1, 2, 2, ""),
                cell("actuator_glass", 5, 2, 3, ""),
                cell("actuator_casing", 4, 2, 3, ""),
                cell("micro_robot", 3, 2, 3, "south"),
                cell("actuator_casing", 2, 2, 3, ""),
                cell("actuator_glass", 1, 2, 3, ""),
                cell("actuator_casing", 4, 2, 4, ""),
                cell("actuator_casing", 2, 2, 4, "")),
            // Step 3: Flight Control Bridge & Twin 4-Meter Radar Gantry Towers (y=3..4)
            execStep(2,
                cell("vision_sensor", 4, 3, 1, ""),
                cell("vision_sensor", 2, 3, 1, ""),
                cell("actuator_casing", 5, 3, 2, ""),
                cell("actuator_casing", 4, 3, 2, ""),
                cell("drone_controller", 3, 3, 2, ""),
                cell("actuator_casing", 2, 3, 2, ""),
                cell("actuator_casing", 1, 3, 2, ""),
                cell("actuator_casing", 4, 3, 3, ""),
                cell("actuator_glass", 3, 3, 3, ""),
                cell("actuator_casing", 2, 3, 3, ""),
                cell("vision_sensor", 5, 4, 2, ""),
                cell("vision_sensor", 1, 4, 2, ""),
                cell("actuator_casing", 4, 4, 3, ""),
                cell("actuator_casing", 2, 4, 3, "")),
            execStep(3, cell("wireless_controller", 3, 4, 3, ""))
        );
    }

    private static Cell cell(String path, int x, int y, int z, String facing) {
        return new Cell("aibotassist:" + path, x, y, z, facing);
    }
    private static Step step(int n, Cell... cells) {
        return new Step(Component.translatable("aibotassist.ponder.workstation.text_" + (n + 1)).getString(), List.of(cells));
    }
    private static Step execStep(int n, Cell... cells) {
        return new Step(Component.translatable("aibotassist.ponder.executor.text_" + (n + 1)).getString(), List.of(cells));
    }
    private StationLesson() {}
}

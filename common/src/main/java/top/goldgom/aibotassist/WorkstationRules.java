package top.goldgom.aibotassist;

/** Gameplay units per active agent. Values are independent of provider billing and token limits. */
public final class WorkstationRules {
    public static final int BASE = 100;

    /** Per-port maximum external I/O throughput limits (per 20-tick second and per single transfer). */
    public static final int POWER_PORT_MAX_FE_PER_SEC = 1600;
    public static final int COOLANT_PORT_MAX_MB_PER_OP = 250;
    public static final int COOLANT_PORT_MAX_MB_PER_SEC = 1000;
    public static final int EXCHANGE_PORT_MAX_ITEMS_PER_OP = 16;
    public static final int EXCHANGE_PORT_MAX_ITEMS_PER_SEC = 64;
    public static final int INTERFACE_PORT_MAX_BANDWIDTH = 600;
    public static final int EXEC_OPERATION_FE = 40;
    public static final PortRule EXEC_PORT_RULE = new PortRule(1, 0, 1, 8);

    public record PortRule(int minPower, int minCoolant, int minExchange, int maxTotalPorts) {}

    public static PortRule portRule(int grade) {
        return switch (grade) {
            case 1 -> new PortRule(1, 1, 1, 8);
            case 2 -> new PortRule(2, 2, 2, 14);
            case 3 -> new PortRule(4, 4, 3, 22);
            default -> new PortRule(0, 0, 0, 0);
        };
    }

    public static int capacity(int grade) { return switch (grade) { case 1 -> BASE; case 2 -> 400; case 3 -> 1600; default -> 0; }; }
    public static int energy(int grade) { return 80 << (3 * (grade - 1)); }
    public static int waterMb(int grade) { return 10 << (3 * (grade - 1)); }
    public static int weight(int index) { return Math.max(0, 100 - 20 * index); }
    public static int modelLoad(String model) {
        return ModelPowerCatalog.units(model);
    }
    private WorkstationRules() {}
}

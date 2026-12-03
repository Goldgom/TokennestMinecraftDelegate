package top.goldgom.aibotassist;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import top.goldgom.aibotassist.api.AgentCapability;

/** Optional hardware for subagent orchestration. Tool domains stay part of the public extension API. */
public enum StationChip {
    ORCHESTRATION;

    public final AgentCapability capability = AgentCapability.ORCHESTRATION;
    public final String title = capability.title;
    public static final int DELEGATION_BIT = 1 << AgentCapability.ORCHESTRATION.ordinal();

    private static final Map<String, AgentCapability> REGISTERED_TOOLS = new ConcurrentHashMap<>();

    static {
        // Pre-seed core protocol & client-side built-in tool mappings without loading client-only classes on dedicated servers.
        registerTool("get_task_status", AgentCapability.REASONING);
        registerTool("cancel_task", AgentCapability.REASONING);
        registerTool("get_operation_history", AgentCapability.REASONING);
        registerTool("list_extensions", AgentCapability.REASONING);

        registerTool("observe_world", AgentCapability.PERCEPTION);
        registerTool("context", AgentCapability.PERCEPTION);
        registerTool("read_xaero_map", AgentCapability.PERCEPTION);

        registerTool("capture_view", AgentCapability.VISION);
        registerTool("capture_map", AgentCapability.VISION);
        registerTool("capture_fakeplayer", AgentCapability.VISION);
        registerTool("show_ponder", AgentCapability.VISION);

        registerTool("query_jei", AgentCapability.KNOWLEDGE);
        registerTool("calculate_materials", AgentCapability.KNOWLEDGE);
        registerTool("read_client_diagnostics", AgentCapability.KNOWLEDGE);

        registerTool("read_memory", AgentCapability.MEMORY);
        registerTool("archive_memory", AgentCapability.MEMORY);

        registerTool("delegate_planning", AgentCapability.ORCHESTRATION);
    }

    public String id() { return capability.chipId(); }

    static String savedItemId(String oldId) {
        return switch (oldId) {
            case "aibotassist:delegation_chip" -> "aibotassist:orchestration_chip";
            case "aibotassist:inference_chip", "aibotassist:survey_chip", "aibotassist:terrain_chip",
                 "aibotassist:logistics_chip", "aibotassist:control_chip", "aibotassist:robotics_chip",
                 "aibotassist:integration_chip", "aibotassist:reasoning_chip", "aibotassist:perception_chip",
                 "aibotassist:vision_chip", "aibotassist:knowledge_chip", "aibotassist:construction_chip",
                 "aibotassist:crafting_chip", "aibotassist:actuation_chip", "aibotassist:memory_chip" -> null;
            default -> oldId;
        };
    }

    public Item item() {
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("aibotassist", id()));
    }

    public static StationChip of(AgentCapability capability) {
        Objects.requireNonNull(capability, "AgentCapability is required");
        return capability == AgentCapability.ORCHESTRATION ? ORCHESTRATION : null;
    }

    /** Record and verify the explicit capability domain of a built-in tool at registration time. */
    public static void registerTool(String toolName, AgentCapability capability) {
        Objects.requireNonNull(toolName, "toolName");
        Objects.requireNonNull(capability, "capability for tool " + toolName);
        AgentCapability prev = REGISTERED_TOOLS.putIfAbsent(toolName, capability);
        if (prev != null && prev != capability) {
            throw new IllegalStateException("Conflicting capability registration for " + toolName + ": " + prev + " vs " + capability);
        }
    }

    public static boolean isUnlocked(int mask, AgentCapability capability) {
        Objects.requireNonNull(capability, "capability");
        return capability != AgentCapability.ORCHESTRATION || mask < 0 || (mask & DELEGATION_BIT) != 0;
    }

    public static boolean available(int mask, String tool) {
        return available(mask, tool, false, false, false);
    }

    public static boolean available(int mask, String tool, boolean hasUnlockedClientExt, boolean hasUnlockedServerExt) {
        return available(mask, tool, hasUnlockedClientExt, hasUnlockedServerExt, false);
    }

    public static boolean available(
        int mask, String tool, boolean hasUnlockedClientExt, boolean hasUnlockedServerExt, boolean hasUnlockedSkill
    ) {
        if (mask < 0) return true;
        if ("execute_task".equals(tool)) return true;
        if ("run_extension".equals(tool)) return hasUnlockedClientExt;
        if ("run_server_extension".equals(tool)) return hasUnlockedServerExt;
        if ("read_skill".equals(tool)) return hasUnlockedSkill;
        StationChip chip = forTool(tool);
        return chip == null || isUnlocked(mask, chip.capability);
    }

    /** Resolves optional hardware after validating the registered capability. */
    public static StationChip forTool(String tool) {
        if ("run_extension".equals(tool) || "run_server_extension".equals(tool) || "read_skill".equals(tool)) {
            throw new IllegalArgumentException("Dynamic dispatcher " + tool + " must resolve per-target AgentCapability");
        }
        AgentCapability cap = REGISTERED_TOOLS.get(tool);
        if (cap == null) {
            // Ensure AgentToolCatalog has initialized its static registrations if called before tools()
            AgentToolCatalog.ensureRegistered();
            cap = REGISTERED_TOOLS.get(tool);
        }
        if (cap == null) {
            throw new IllegalArgumentException("未声明能力大类的内置工具: " + tool);
        }
        return of(cap);
    }
}

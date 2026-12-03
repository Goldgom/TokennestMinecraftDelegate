package top.goldgom.aibotassist.api;

import java.util.Locale;

/**
 * High-level model capability domains used by skills and extensions. Only orchestration needs hardware in modes 3 and 4.
 * Every built-in tool and every mod-registered extension operation must declare its {@link AgentCapability}.
 */
public enum AgentCapability {
    /** Base LLM dialogue loop, task status tracking, cancellation & extension discovery. */
    REASONING("核心推理"),
    /** World & environment sensing: terrain/area scan, entities, machine state, rules & waypoints. */
    PERCEPTION("环境感知"),
    /** Multimodal vision & visual storyboarding: screen/map/remote view capture & 3D Ponder scenes. */
    VISION("多模态视觉"),
    /** Knowledge retrieval & diagnostics: domain skills, registries, JEI/EMI recipes, cost trees & logs. */
    KNOWLEDGE("知识检索"),
    /** 3D spatial planning, block construction, excavation, verification & structural repair. */
    CONSTRUCTION("空间建造"),
    /** Inventory inspection, nearby container logistics, recursive crafting & machine processing. */
    CRAFTING("合成制造"),
    /** Command authoring/execution & embodied FakePlayer actuation. */
    ACTUATION("指令控制"),
    /** Cross-session persistent task memory retrieval & verified archiving. */
    MEMORY("长期记忆"),
    /** Parallel subagent delegation & multi-model task orchestration. */
    ORCHESTRATION("协同编排");

    public final String title;

    AgentCapability(String title) {
        this.title = title;
    }

    public String chipId() {
        return name().toLowerCase(Locale.ROOT) + "_chip";
    }
}

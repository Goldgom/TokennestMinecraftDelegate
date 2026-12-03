package top.goldgom.aibotassist;

import com.google.gson.*;
import java.nio.file.*;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class AgentSkillsTest {
    @TempDir Path tempDir;

    @Test
    void modApiWinsInEitherOrderAndDisablingAlsoStopsHistoryCardsAndSkills() throws Exception {
        var card=new AgentClientExtensions.Card(){
            public int height(){return 18;}
            public void draw(JsonObject data,net.minecraft.client.gui.GuiGraphics g,int width,int x,int y){}
        };
        java.util.function.Consumer<AgentClientExtensions.Builder> api=b->{
            b.skill("navigation",top.goldgom.aibotassist.api.AgentCapability.PERCEPTION,"Navigation","Marks",List.of("waypoint"),"Native waypoint skill");
            b.card("map",card);
            b.operation("waypoint",top.goldgom.aibotassist.api.AgentCapability.PERCEPTION,"Save","{name}",a->a.deepCopy());
        };
        var ids=List.of("map_api_test_a","map_api_test_b");
        try {
            AgentClientExtensions.registerBuiltin(ids.getFirst(),"Fallback",b->{});
            AgentClientExtensions.register(ids.getFirst(),"API",api);
            AgentClientExtensions.register(ids.getLast(),"API",api);
            AgentClientExtensions.registerBuiltin(ids.getLast(),"Fallback",b->{});
            for(String id:ids){
                var extension=AgentClientExtensions.active(id);
                assertFalse(extension.builtin());
                assertSame(card,AgentClientExtensions.card(id+":map"));
                var req=new JsonObject();req.addProperty("name",id+":navigation");
                assertEquals("Native waypoint skill",AgentSkills.read(req).get("content").getAsString());
                assertEquals(req,extension.operations().get(id+":waypoint").handler().execute(req));
            }
            assertThrows(IllegalArgumentException.class,()->AgentClientExtensions.register(ids.getFirst(),"Duplicate",api));
        } finally {AgentClientExtensions.setDisabled(ids);}
        assertNull(AgentClientExtensions.active(ids.getFirst()));
        assertNull(AgentClientExtensions.card(ids.getLast()+":map"));
        var req=new JsonObject();req.addProperty("name",ids.getLast()+":navigation");
        assertThrows(IllegalArgumentException.class,()->AgentSkills.read(req));
    }

    @Test
    void allBundledDomainSkillsAreDiscoverableAndReadable() throws Exception {
        JsonObject listing = AgentSkills.read(new JsonObject());
        assertEquals("completed", listing.get("status").getAsString());
        JsonArray skills = listing.getAsJsonArray("skills");
        assertEquals(5, skills.size());

        List<String> names = new ArrayList<>();
        for (JsonElement el : skills) {
            JsonObject s = el.getAsJsonObject();
            String name = s.get("name").getAsString();
            names.add(name);
            assertEquals("builtin", s.get("source").getAsString());

            JsonObject req = new JsonObject();
            req.addProperty("name", name);
            JsonObject detail = AgentSkills.read(req);
            assertEquals("completed", detail.get("status").getAsString());
            assertTrue(detail.get("content").getAsString().length() > 200, "Skill content should be substantive: " + name);
        }
        assertEquals(List.of(
            "minecraft-architecture",
            "minecraft-redstone",
            "minecraft-survival-crafting",
            "minecraft-modded-diagnostics",
            "minecraft-commands-fakeplayer"
        ), names);
    }

    @Test
    void customWorkspaceSkillsSupportFrontmatterAndEnforcePathConfinement() throws Exception {
        Path customFolder = tempDir.resolve("create-contraptions");
        Files.createDirectories(customFolder);
        Files.writeString(customFolder.resolve("SKILL.md"), """
            ---
            title: 机械动力装置指南
            description: 齿轮转速、应力计算与传送带产线规则
            keywords: [应力, 齿轮, create]
            ---
            # 机械动力
            检查应力上限与旋转方向。
            """);
        Files.writeString(tempDir.resolve("botania-mana.md"), "# 植物魔法魔力池\n使用魔力发射器对准魔力池。");

        List<AgentSkills.SkillMeta> discovered = AgentSkills.discover(tempDir);
        assertEquals(7, discovered.size());

        JsonObject req = new JsonObject();
        req.addProperty("name", "create-contraptions");
        JsonObject loaded = AgentSkills.read(req, tempDir, true, Set.of());
        assertEquals("custom", loaded.get("source").getAsString());
        assertTrue(loaded.get("content").getAsString().contains("应力上限"));

        // Reject path traversal and invalid slugs
        for (String bad : List.of("../../private/local.key", "../secret", "UPPERCASE", "", "a/b")) {
            JsonObject badReq = new JsonObject();
            badReq.addProperty("name", bad);
            if (!bad.isBlank()) {
                assertThrows(IllegalArgumentException.class, () -> AgentSkills.read(badReq, tempDir, true, Set.of()));
            }
        }
    }

    @Test
    void disabledSkillsAndMasterSwitchAreRespected() throws Exception {
        JsonObject off = AgentSkills.read(new JsonObject(), null, false, Set.of());
        assertEquals(0, off.getAsJsonArray("skills").size());
        assertEquals("", AgentSkills.systemGuidance("帮我造红石活塞门", null, false, true, Set.of()));

        JsonObject req = new JsonObject();
        req.addProperty("name", "minecraft-redstone");
        JsonObject rejected = AgentSkills.read(req, null, true, Set.of("minecraft-redstone"));
        assertEquals("rejected", rejected.get("status").getAsString());
    }

    @Test
    void promptIntentMatchingUsesLatestRequestWithoutTriggeringOnOldHistory() {
        List<AgentSkills.SkillMeta> active = AgentSkills.builtins();
        String contextualPrompt = """
            以下是当前世界中最近的对话，仅作为对话背景。
            玩家：帮我修一下红石活塞门
            助手：已经修好了。

            当前玩家请求：
            帮我建一间双层橡木小屋
            """;
        List<AgentSkills.SkillMeta> matched = AgentSkills.matchPrompt(contextualPrompt, active);
        assertEquals(1, matched.size());
        assertEquals("minecraft-architecture", matched.getFirst().name());

        String guidance = AgentSkills.systemGuidance("检查眼前中继器和漏斗为什么不出货", null, true, true, Set.of());
        assertTrue(guidance.contains("minecraft-redstone"));
        assertTrue(guidance.contains("信号输入侧"));
    }

    @Test
    void unadaptedModOperationsGuideAgentTowardServerBuiltInFakePlayerWithRealBoundaries() throws Exception {
        String modGuidance = AgentSkills.systemGuidance("帮我用扳手调整这个未适配模组机器的朝向", null, true, true, Set.of());
        assertTrue(modGuidance.contains("minecraft-modded-diagnostics"));
        assertTrue(modGuidance.contains("minecraft-commands-fakeplayer"));
        assertTrue(modGuidance.contains("fakeplayer_control"));

        JsonObject moddedReq = new JsonObject();
        moddedReq.addProperty("name", "minecraft-modded-diagnostics");
        String moddedSkill = AgentSkills.read(moddedReq).get("content").getAsString();
        assertTrue(moddedSkill.contains("fakeplayer_control"));
        assertTrue(moddedSkill.contains("list_extensions"));
        assertTrue(moddedSkill.contains("GUI"));

        JsonObject fakeReq = new JsonObject();
        fakeReq.addProperty("name", "minecraft-commands-fakeplayer");
        String fakeSkill = AgentSkills.read(fakeReq).get("content").getAsString();
        assertTrue(fakeSkill.contains("没有直接适配兼容的模组"));
        assertTrue(fakeSkill.contains("interaction_result"));
        assertTrue(fakeSkill.contains("GUI"));

        assertTrue(top.goldgom.aibotassist.client.PiBridge.SYSTEM.contains("没有直接适配兼容的模组操作"));
        assertTrue(top.goldgom.aibotassist.client.PiBridge.SYSTEM.contains("fakeplayer_control"));
        assertTrue(top.goldgom.aibotassist.client.PiBridge.SYSTEM.contains("run_server_extension"));

        JsonArray tools = new JsonArray();
        AgentToolCatalog.append(tools);
        String fakeToolDesc = "";
        for (JsonElement el : tools) {
            JsonObject fn = el.getAsJsonObject().getAsJsonObject("function");
            if ("fakeplayer_control".equals(fn.get("name").getAsString())) {
                fakeToolDesc = fn.get("description").getAsString();
                break;
            }
        }
        assertTrue(fakeToolDesc.contains("没有直接适配兼容的模组"));
        assertTrue(fakeToolDesc.contains("GUI"));
    }
}

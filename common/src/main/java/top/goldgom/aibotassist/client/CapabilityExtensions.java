package top.goldgom.aibotassist.client;

import com.google.gson.*;
import dev.architectury.platform.Platform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.client.Minecraft;
import top.goldgom.aibotassist.*;
import top.goldgom.aibotassist.api.AgentCapability;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import top.goldgom.aibotassist.client.compat.NativeMap;

public final class CapabilityExtensions {
    static void init() {
        for (String id : List.of("create", "mekanism", "jei", "emi", "journeymap", "xaerominimap", "xaeroworldmap")) {
            if (!Platform.isModLoaded(id)) continue;
            String name = Platform.getMod(id).getName();
            AgentClientExtensions.registerBuiltin(id, name, b -> {
                switch (id) {
                    case "create" -> {
                        bundled(b, "create-machines", AgentCapability.KNOWLEDGE);
                        b.operation("ponder", AgentCapability.VISION, "Publish a native Ponder scene", "{item?,title?,steps?}", ClientIntegrations::showPonder);
                        guideCard(b, "ponder", "ponder");
                    }
                    case "mekanism" -> bundled(b, "mekanism-machines", AgentCapability.KNOWLEDGE);
                    case "jei", "emi" -> {
                        bundled(b, "jei-recipes", AgentCapability.KNOWLEDGE);
                        b.operation("recipes", AgentCapability.KNOWLEDGE, "Search viewer recipes", "{item?,role?,category?,offset?,limit?}",
                            a -> id.equals("jei") ? top.goldgom.aibotassist.client.compat.JeiAccess.query(a) : top.goldgom.aibotassist.client.compat.EmiGuide.query(a));
                        b.operation("materials", AgentCapability.KNOWLEDGE, "Calculate the selected route", "{item,count?,recipe?}", ClientIntegrations::calculate);
                        guideCard(b, "recipe", "recipe_view");
                        guideCard(b, "tree", "craft_tree");
                    }
                    default -> NativeMap.register(id, b);
                }
            });
        }
    }

    private static void guideCard(AgentClientExtensions.Builder b, String localId, String kind) {
        b.card(localId, new AgentClientExtensions.Card() {
            public int height() { return 24; }
            public void draw(JsonObject data, net.minecraft.client.gui.GuiGraphics g, int w, int x, int y) {
                var spec = Objects.requireNonNull(GuideSpec.parse(data, kind));
                g.fill(0, 0, w, 24, 0xff273e50);
                var font = Minecraft.getInstance().font;
                String label = AgentUi.tr("guide." + kind).getString() + " · " + GuideRecipes.stack(spec.item()).getHoverName().getString();
                g.drawString(font, font.plainSubstrByWidth(label, Math.max(1, w - 10)), 5, 8, 0xffbee7ef);
            }
            public void click(JsonObject data, int width, int x, int y) {
                if (Minecraft.getInstance().screen instanceof AgentChatScreen chat)
                    chat.openGuide(Objects.requireNonNull(GuideSpec.parse(data, kind)));
            }
        });
    }

    private static void bundled(AgentClientExtensions.Builder b, String slug, AgentCapability capability) {
        var meta = AgentSkills.builtins().stream().filter(s -> s.name().equals(slug)).findFirst().orElseThrow();
        try (var input = Objects.requireNonNull(AgentSkills.class.getResourceAsStream("/aibotassist/skills/" + slug + "/SKILL.md"))) {
            b.skill(slug, capability, meta.title(), meta.description(), meta.keywords(), new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException error) {
            throw new IllegalStateException(slug, error);
        }
    }

    public static AgentCapability capabilityOf(JsonObject args) {
        if (args == null || !args.has("id") || args.get("id").isJsonNull()) return null;
        String id = args.get("id").getAsString();
        var ext = AgentClientExtensions.owner(id);
        var op = ext == null ? null : ext.operations().get(id);
        return op == null ? null : op.capability();
    }

    public static boolean hasAnyUnlockedClientOperation(int mask) {
        for (var ext : AgentClientExtensions.installed()) {
            if (AgentClientExtensions.active(ext.modId()) == null) continue;
            for (var op : ext.operations().values()) {
                if (StationChip.isUnlocked(mask, op.capability())) return true;
            }
        }
        return false;
    }

    public static boolean hasAnyUnlockedServerOperation(int mask) {
        for (var e : ClientServerApi.extensions.entrySet()) {
            if (!AgentClientExtensions.enabled(e.getKey().split(":", 2)[0])) continue;
            AgentCapability cap = serverEntryCapability(e.getValue());
            if (cap != null && StationChip.isUnlocked(mask, cap)) return true;
        }
        return false;
    }

    private static AgentCapability serverEntryCapability(JsonElement el) {
        if (el != null && el.isJsonObject() && el.getAsJsonObject().has("capability")) {
            try { return AgentCapability.valueOf(el.getAsJsonObject().get("capability").getAsString()); }
            catch (IllegalArgumentException ignored) { return null; }
        }
        return null;
    }

    public static JsonObject catalog() {
        int mask = ClientVision.stationChips;
        JsonObject out = AdvancedTools.ok();
        var entries = new JsonArray();
        for (var ext : AgentClientExtensions.installed()) {
            if (AgentClientExtensions.active(ext.modId()) == null) continue;
            var row = new JsonObject();
            row.addProperty("modid", ext.modId());
            row.addProperty("source", ext.builtin() ? "builtin" : "api");
            var visibleSkills = new ArrayList<String>();
            ext.skills().forEach((sid, sk) -> {
                if (StationChip.isUnlocked(mask, sk.capability())) visibleSkills.add(sid);
            });
            row.add("skills", AIBotAssist.JSON.toJsonTree(visibleSkills));
            row.add("cards", AIBotAssist.JSON.toJsonTree(ext.cards().keySet()));
            var ops = new JsonObject();
            ext.operations().forEach((id, op) -> {
                if (StationChip.isUnlocked(mask, op.capability())) {
                    ops.addProperty(id, op.description() + " " + op.arguments() + " [" + op.capability().name() + "]");
                }
            });
            row.add("operations", ops);
            entries.add(row);
        }
        out.add("extensions", entries);
        var server = new JsonObject();
        ClientServerApi.extensions.entrySet().forEach(e -> {
            if (!AgentClientExtensions.enabled(e.getKey().split(":", 2)[0])) return;
            AgentCapability cap = serverEntryCapability(e.getValue());
            if (cap != null && StationChip.isUnlocked(mask, cap)) {
                String summary = e.getValue().isJsonObject() && e.getValue().getAsJsonObject().has("summary")
                    ? e.getValue().getAsJsonObject().get("summary").getAsString()
                    : e.getValue().toString();
                server.addProperty(e.getKey(), summary);
            }
        });
        out.add("server_operations", server);
        return out;
    }

    public static JsonObject execute(JsonObject args) throws Exception {
        String id = args.get("id").getAsString();
        var ext = AgentClientExtensions.owner(id);
        var op = ext == null ? null : ext.operations().get(id);
        if (op == null) return AdvancedTools.error("extension_operation_unavailable");
        if (!StationChip.isUnlocked(ClientVision.stationChips, op.capability())) {
            return AdvancedTools.error("需要在所连终端装载「" + op.capability().title + "芯片组」以解锁 " + id);
        }
        if (Minecraft.getInstance().level == null || Minecraft.getInstance().player == null)
            return AdvancedTools.error("no_client_world");
        String json = args.has("arguments") ? args.get("arguments").getAsString() : "{}";
        if (json.length() > 8192) throw new IllegalArgumentException("payload_too_large");
        return Objects.requireNonNull(op.handler().execute(JsonParser.parseString(json).getAsJsonObject()));
    }

    private CapabilityExtensions() {}
}

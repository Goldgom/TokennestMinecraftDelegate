package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import top.goldgom.aibotassist.StationBlocks;
import top.goldgom.aibotassist.WorkstationRules;

final class StationControlScreen extends Screen {
    private record ClickBox(int x, int y, int w, int h, Runnable action) {
        boolean contains(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private final Screen parent;
    private JsonObject state;
    private int tab = 0; // 0: 状态总览, 1: 模块装配, 2: 集群/连接, 3: 组网指南
    private int selected, age, modelIndex;
    private int installedScroll, backpackScroll;
    private boolean secondaryEquipment;
    private boolean showTelemetry;
    private boolean waiting;
    private String message = "";
    private final List<ClickBox> clickBoxes = new ArrayList<>();
    private final StationRepairPanel repairPanel = new StationRepairPanel();

    StationControlScreen(JsonObject state) { this(null, state); }
    StationControlScreen(Screen parent, JsonObject state) {
        super(tr("title"));
        this.parent = parent;
        this.state = state;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("aibotassist.station." + key, args);
    }

    private boolean isPortable() {
        return state.has("portable") && state.get("portable").getAsBoolean();
    }

    private boolean isExecutor() {
        return state.has("unitKind") && "executor".equals(state.get("unitKind").getAsString());
    }

    private boolean repairOnly() {
        return state.has("tier") && state.get("tier").getAsInt() == 2;
    }

    private boolean hasRepair() {
        return state.has("repair") && !state.getAsJsonArray("repair").isEmpty();
    }

    private boolean showingRepair() {
        return tab == 0 && hasRepair() && !showTelemetry;
    }

    private List<String> availableModels() {
        if (!ClientServerApi.shared()) return List.of(ClientMod.settings.model);
        var list = ClientServerApi.sharedModels;
        return list.isEmpty() ? List.of(ClientServerApi.policy().model()) : list;
    }

    private String model() {
        var models = availableModels();
        return models.get(Math.floorMod(modelIndex, models.size()));
    }

    private JsonArray nodes() {
        return state.has("nodes") ? state.getAsJsonArray("nodes") : new JsonArray();
    }

    private JsonObject node() {
        var arr = nodes();
        if (arr.isEmpty()) return new JsonObject();
        selected = Math.clamp(selected, 0, arr.size() - 1);
        return arr.get(selected).getAsJsonObject();
    }

    private int panelW() { return Math.min(436, width - 12); }
    private int panelH() { return Math.min(242, height - 10); }
    private int left() { return (width - panelW()) / 2; }
    private int top() { return Math.max(4, (height - panelH()) / 2); }

    @Override
    protected void init() {
        clearWidgets();
        boolean portable = isPortable();
        boolean executor = isExecutor();
        if (!executor) secondaryEquipment = true;
        if (portable) tab = 0;
        selected = Math.clamp(selected, 0, Math.max(0, nodes().size() - 1));
        int x = left(), y = top(), w = panelW(), h = panelH();

        addRenderableWidget(new AgentUi.CyberButton(x + w - 21, y + 3, 18, 16, Component.literal("×"), 0xFFF26D6D, this::onClose));

        if (repairOnly()) return;

        if (portable) {
            addRenderableWidget(new AgentUi.CyberButton(x + w - 94, y + h - 22, 86, 16,
                Component.translatable("gui.done"), 0xFF56CFF5, this::onClose));
            return;
        }

        String[] tabKeys = executor
            ? new String[]{"tab_exec_overview", "tab_tools", "tab_exec_links", "tab_guide"}
            : new String[]{"tab_overview", "tab_modules", "tab_cluster", "tab_guide"};
        int[] accents = {0xFF56DCF5, 0xFF4BE898, 0xFFF2C97D, 0xFFB388FF};
        int tabAreaW = w - 16;
        int tabW = (tabAreaW - 6) / 4;
        for (int i = 0; i < 4; i++) {
            final int targetTab = i;
            int bx = x + 8 + i * (tabW + 2);
            int bw = (i == 3) ? (x + w - 8 - bx) : tabW;
            var btn = new AgentUi.CyberButton(bx, y + 24, bw, 17, tr(tabKeys[i]), accents[i], () -> {
                tab = targetTab;
                showTelemetry = false;
                installedScroll = 0;
                backpackScroll = 0;
                message = "";
                init();
            });
            btn.setSelectedTab(tab == i);
            addRenderableWidget(btn);
        }

        boolean nearby = !state.has("nearby") || state.get("nearby").getAsBoolean();

        if (tab == 0) {
            addRenderableWidget(new AgentUi.CyberButton(x + w - 108, y + h - 22, 100, 16,
                tr(executor ? "tab_tools" : "tab_modules"), 0xFF4BE898, () -> { tab = 1; init(); }));
            long peerPos = executor
                ? (state.has("firstServerPos") ? state.get("firstServerPos").getAsLong() : 0L)
                : (state.has("firstExecutorPos") ? state.get("firstExecutorPos").getAsLong() : 0L);
            if (peerPos != 0L) {
                addRenderableWidget(new AgentUi.CyberButton(x + w - 216, y + h - 22, 104, 16,
                    tr(executor ? "goto_server" : "goto_executor"), 0xFFF5B855,
                    () -> switchTargetPos(peerPos)));
            }
        } else if (tab == 1) {
            int actionY = y + 65;
            int third = (w - 22) / 3;
            var autoBtn = new AgentUi.CyberButton(x + 8, actionY, third, 17,
                tr("equip_category"), 0xFF4BE898, () -> request("auto_equip", p -> p.addProperty("category",
                    executor ? (secondaryEquipment ? "hardware" : "tool") : "chip")));
            autoBtn.active = nearby;
            addRenderableWidget(autoBtn);

            var invBtn = new AgentUi.CyberButton(x + 8 + third + 3, actionY, third, 17,
                tr("open_slots"), 0xFF56CFF5, () -> request("inventory", null));
            invBtn.active = nearby;
            addRenderableWidget(invBtn);

            int thirdW = x + w - 8 - (x + 8 + (third + 3) * 2);
            if (executor && secondaryEquipment) {
                var pairBtn = new AgentUi.CyberButton(x + 8 + (third + 3) * 2, actionY, thirdW, 17,
                    tr("pair_wireless"), 0xFFF2C97D, () -> request("pair_wireless", null));
                pairBtn.active = nearby;
                addRenderableWidget(pairBtn);
            }
            if (!executor && state.has("firstExecutorPos") && state.get("firstExecutorPos").getAsLong() != 0L) {
                long target = state.get("firstExecutorPos").getAsLong();
                addRenderableWidget(new AgentUi.CyberButton(x + w - 112, y + h - 22, 104, 16,
                    tr("configure_tools"), 0xFFF2C97D, () -> switchTargetPos(target, 1)));
            }
            int categoryCount = executor ? 2 : 1;
            int categoryW = executor ? (w - 18) / 2 : w - 16;
            for (int idx = 0; idx < categoryCount; idx++) {
                boolean secondary = idx == 1;
                String label = executor ? (secondary ? "hardware_category" : "tool_category") : "subagent_category";
                var category = new AgentUi.CyberButton(x + 8 + idx * (categoryW + 2), y + 45, categoryW, 17,
                    tr(label), 0xFF56CFF5, () -> {
                        secondaryEquipment = executor ? secondary : true;
                        installedScroll = backpackScroll = 0;
                        init();
                    });
                category.setSelectedTab(executor ? secondaryEquipment == secondary : true);
                addRenderableWidget(category);
            }
        } else if (tab == 2 && !executor) {
            int ctrlY = y + h - 24;
            addRenderableWidget(new AgentUi.CyberButton(x + 8, ctrlY, 24, 17, Component.literal("◀"), 0xFF56CFF5, () -> {
                if (!nodes().isEmpty()) selected = Math.floorMod(selected - 1, nodes().size());
            }));
            addRenderableWidget(new AgentUi.CyberButton(x + 35, ctrlY, 24, 17, Component.literal("▶"), 0xFF56CFF5, () -> {
                if (!nodes().isEmpty()) selected = (selected + 1) % nodes().size();
            }));
            addRenderableWidget(new AgentUi.CyberButton(x + 64, ctrlY, 136, 17, tr("promote"), 0xFFF2C97D,
                () -> request("promote", null)));
            if (availableModels().size() > 1) {
                addRenderableWidget(new AgentUi.CyberButton(x + 204, ctrlY, w - 212, 17, tr("cycle_model"), 0xFFB388FF,
                    () -> modelIndex++));
            }
        } else if (tab == 3 && HandbookClient.available()) {
            addRenderableWidget(new AgentUi.CyberButton(x + w - 134, y + h - 22, 126, 16,
                tr("open_handbook"), 0xFF56E0C8, HandbookClient::openWorkstationGuide));
        }
    }

    private void switchTargetPos(long nextPos) {
        switchTargetPos(nextPos, 0);
    }

    private void switchTargetPos(long nextPos, int nextTab) {
        if (waiting || nextPos == 0L) return;
        var packet = new JsonObject();
        packet.addProperty("pos", nextPos);
        packet.addProperty("model", model());
        packet.addProperty("command", "view");
        waiting = true;
        ClientServerApi.station("panel", packet).whenComplete((result, error) -> minecraft.execute(() -> {
            if (minecraft.screen != this) return;
            waiting = false;
            if (error != null) {
                message = error.getMessage();
                return;
            }
            if (result != null && result.has("nodes")) {
                state = result;
                secondaryEquipment = false;
                showTelemetry = false;
                repairPanel.reset();
                installedScroll = backpackScroll = 0;
                tab = nextTab;
                selected = 0;
                message = "";
                init();
            }
        }));
    }

    private void request(String command, ConsumerPacket extra) {
        if (waiting) return;
        var packet = new JsonObject();
        if (!isPortable() && state.has("pos")) {
            packet.addProperty("pos", state.get("pos").getAsLong());
        }
        if (!nodes().isEmpty()) packet.addProperty("target", node().get("pos").getAsLong());
        packet.addProperty("model", model());
        packet.addProperty("command", command);
        if (extra != null) extra.accept(packet);
        waiting = true;
        ClientServerApi.station("panel", packet).whenComplete((result, error) -> minecraft.execute(() -> {
            if (minecraft.screen != this) return;
            waiting = false;
            if (error != null) {
                message = error.getMessage();
                return;
            }
            if (result.has("nodes")) {
                boolean refreshControls = !Objects.equals(state.get("nearby"), result.get("nearby"))
                    || !Objects.equals(state.get("firstExecutorPos"), result.get("firstExecutorPos"))
                    || !Objects.equals(state.get("firstServerPos"), result.get("firstServerPos"))
                    || !Objects.equals(state.get("unitKind"), result.get("unitKind"))
                    || !Objects.equals(state.get("portable"), result.get("portable"))
                    || !Objects.equals(state.get("tier"), result.get("tier"));
                state = result;
                selected = Math.clamp(selected, 0, Math.max(0, nodes().size() - 1));
                if (refreshControls) init();
                if (command.equals("pair_wireless")) message = tr("wireless_paired_ok").getString();
                else if (command.equals("auto_equip") && result.has("equipped")) {
                    int n = result.get("equipped").getAsInt();
                    message = (n > 0 ? tr("auto_equipped_count", n) : tr("auto_equipped_none")).getString();
                } else {
                    message = "";
                }
            }
        }));
    }

    @FunctionalInterface
    private interface ConsumerPacket { void accept(JsonObject p); }

    @Override
    public void tick() {
        boolean canView = repairOnly() ? ClientMod.survivalTier == 2 : ClientMod.survivalTier >= 3;
        if (!canView) {
            onClose();
            return;
        }
        if (++age % 30 == 1) request("view", null);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float tick) {
        clickBoxes.clear();
        g.fill(0, 0, width, height, 0x92060B11);
        int x = left(), y = top(), w = panelW(), h = panelH();

        boolean portable = isPortable();
        boolean executor = isExecutor();
        int frameAccent = portable ? 0xFFB87CFF : executor ? 0xFFE8A246 : 0xFF3A5C80;
        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, frameAccent);
        g.fill(x, y, x + w, y + h, 0xFF0E1722);
        g.fill(x, y, x + w, y + 21, portable ? 0xFF211838 : executor ? 0xFF2B2014 : 0xFF17263A);
        g.fill(x, y + 21, x + w, y + 22, portable ? 0xFF9C6BFF : executor ? 0xFFD99338 : 0xFF325274);

        if (portable) {
            String headerText = tr("portable_header").getString();
            g.drawString(font, font.plainSubstrByWidth(headerText, w - 34), x + 9, y + 6, 0xFFF5DE93, false);
            renderPortableOverview(g, x, y, w, h, tick);
        } else {
            String coord = state.has("coord") ? state.get("coord").getAsString() : "";
            boolean nearby = !state.has("nearby") || state.get("nearby").getAsBoolean();
            String modeTag = Component.translatable("aibotassist.survival.tier" + ClientMod.survivalTier).getString();
            String wirelessSuffix = nearby ? "" : (" (" + tr("wireless_tag").getString() + ")");
            String headerKey = executor ? "executor_header" : "rack_header";
            String headerText = tr(headerKey, modeTag).getString() + (coord.isEmpty() ? "" : "  [" + coord + "]") + wirelessSuffix;
            g.drawString(font, font.plainSubstrByWidth(headerText, w - 34), x + 9, y + 6, executor ? 0xFFFDE8BE : 0xFFEAF4FF, false);

            switch (tab) {
                case 0 -> {
                    if (executor) renderExecutorOverviewTab(g, x, y, w, h, tick);
                    else if (showingRepair()) {
                        int bodyTop = y + (repairOnly() ? 28 : 44);
                        repairPanel.render(g, font, state.getAsJsonArray("repair"), state.get("tier").getAsInt(),
                            x + 8, bodyTop, w - 16, y + h - 26 - bodyTop);
                    } else if (repairOnly()) {
                        g.drawWordWrap(font, StationRepairPanel.text("restored"), x + 10, y + 34, w - 20, 0xFF5EE8A8);
                    } else renderOverviewTab(g, x, y, w, h, tick);
                }
                case 1 -> renderModulesTab(g, x, y, w, h, mx, my);
                case 2 -> renderClusterTab(g, x, y, w, h);
                default -> renderGuideTab(g, x, y, w, h);
            }
        }

        if (tab == 0 && !repairOnly() && hasRepair()) {
            var label = StationRepairPanel.text(showTelemetry ? "open" : "telemetry");
            int by = y + h - 22;
            int bw = Math.min(96, w - 228);
            if (bw >= 30) {
                var button = new AgentUi.CyberButton(x + 8, by, bw, 16, label, 0xFFF5B855, () -> showTelemetry = !showTelemetry);
                button.render(g, mx, my, tick);
                clickBoxes.add(new ClickBox(x + 8, by, bw, 16, () -> showTelemetry = !showTelemetry));
            }
        }
        if (message != null && !message.isEmpty()) {
            int messageX = x + (hasRepair() && tab == 0 && !repairOnly() ? 108 : 10);
            int messageW = Math.max(0, x + w - 218 - messageX);
            g.drawString(font, font.plainSubstrByWidth(message, messageW), messageX, y + h - 18, 0xFFF2C97D, false);
            if (my >= y + h - 23 && my < y + h - 5 && mx >= messageX && mx < messageX + messageW) {
                g.renderTooltip(font, font.split(Component.literal(message), Math.min(w - 24, 230)), mx, my);
            }
        }

        for (var child : children()) {
            if (child instanceof Renderable r) r.render(g, mx, my, tick);
        }
    }

    private void renderPortableOverview(GuiGraphics g, int x, int y, int w, int h, float tick) {
        int bodyTop = y + 28, bodyBottom = y + h - 26;
        int vpL = x + 8, vpR = x + 132;
        g.fill(vpL, bodyTop, vpR, bodyBottom, 0xFF0A0D1A);
        g.fill(vpL, bodyTop, vpR, bodyTop + 1, 0xFF8C5CE6);
        g.fill(vpL, bodyBottom - 1, vpR, bodyBottom, 0xFF8C5CE6);

        int cx = (vpL + vpR) / 2, cy = (bodyTop + bodyBottom) / 2 - 4;
        int pulse = (int) (18 + 6 * Math.sin((age + tick) * 0.1));
        g.fill(cx - pulse - 6, cy - pulse - 6, cx + pulse + 6, cy + pulse + 6, 0x229C6BFF);
        g.fill(cx - pulse, cy - pulse, cx + pulse, cy + pulse, 0x4456DCF5);
        g.pose().pushPose();
        g.pose().translate(cx - 24f, cy - 24f, 50f);
        g.pose().scale(3.0f, 3.0f, 1.0f);
        g.renderItem(new ItemStack(StationBlocks.CREATIVE_REMOTE.get()), 0, 0);
        g.pose().popPose();

        g.drawCenteredString(font, tr("portable_online"), cx, bodyTop + 6, 0xFF6CF7B8);
        g.drawCenteredString(font, tr("portable_self_server"), cx, bodyBottom - 25, 0xFFE6C875);
        g.drawCenteredString(font, tr("portable_no_cluster"), cx, bodyBottom - 13, 0xFFFF8F8F);

        int rx = x + 138, rw = w - 146;
        drawFullBar(g, rx, bodyTop + 2,  rw, tr("portable_cap_label").getString(), tr("portable_cap_val").getString(), 0xFFB87CFF);
        drawFullBar(g, rx, bodyTop + 22, rw, tr("portable_power_label").getString(), tr("portable_power_val").getString(), 0xFF4BE898);
        drawFullBar(g, rx, bodyTop + 42, rw, tr("portable_drone_label").getString(), tr("portable_drone_val", state.has("droneCount") ? Math.max(1, state.get("droneCount").getAsInt()) : 6).getString(), 0xFF56DCF5);
        drawFullBar(g, rx, bodyTop + 62, rw, tr("portable_net_label").getString(), tr("portable_net_val").getString(), 0xFFF2A65A);

        renderDelegationStatus(g, rx, bodyTop + 86, rw);
        g.drawString(font, tr("portable_footer"), x + 10, y + h - 18, 0xFFC5B3F9, false);
    }

    private void drawFullBar(GuiGraphics g, int x, int y, int w, String label, String valText, int barColor) {
        g.drawString(font, label, x, y, 0xFFE2EEFA, false);
        int vw = font.width(valText);
        g.drawString(font, font.plainSubstrByWidth(valText, Math.max(40, w - 76)), Math.max(x + 74, x + w - vw), y, 0xFFB8D4F0, false);
        g.fill(x, y + 10, x + w, y + 15, barColor);
        g.fill(x, y + 10, x + w, y + 11, 0x55FFFFFF);
    }

    private void renderExecutorOverviewTab(GuiGraphics g, int x, int y, int w, int h, float tick) {
        int bodyTop = y + 44, bodyBottom = y + h - 26;
        int vpL = x + 8, vpR = x + 132;
        g.fill(vpL, bodyTop, vpR, bodyBottom, 0xFF0C1016);
        g.fill(vpL, bodyTop, vpR, bodyTop + 1, 0xFF6B4E26);
        g.fill(vpL, bodyBottom - 1, vpR, bodyBottom, 0xFF6B4E26);

        int grade = state.get("grade").getAsInt();
        float yaw = 216f + (float) Math.sin((age + tick) * 0.04) * 14f;
        MultiblockPreviewRenderer.renderExecutor(g, 4, (vpL + vpR) * 0.5f, (bodyTop + bodyBottom) * 0.5f - 4f, 12.2f, yaw);

        String health = state.has("health") ? state.get("health").getAsString() : "";
        boolean healthy = grade > 0 && health.isEmpty();
        var statusBadge = healthy ? tr("status_online") : Component.literal("▲ " + (grade == 0 ? tr("status_unformed").getString() : health));
        g.drawWordWrap(font, statusBadge, vpL + 4, bodyTop + 5, vpR - vpL - 8, healthy ? 0xFF5EE8A8 : 0xFFF5B855);

        boolean wireless = state.has("wireless") && state.get("wireless").getAsBoolean();
        int pPorts = state.has("powerPorts") ? state.get("powerPorts").getAsInt() : 0;
        int ePorts = state.has("exchangePorts") ? state.get("exchangePorts").getAsInt() : 0;
        int ifaces = state.has("interfaces") ? state.get("interfaces").getAsInt() : 0;
        String subTop = "3×3×3 · " + tr(wireless ? "wireless_tag" : "wired_tag").getString();
        String subPorts = tr("exec_ports_summary", pPorts, ePorts, ifaces).getString();
        g.drawCenteredString(font, font.plainSubstrByWidth(subTop, 120), (vpL + vpR) / 2, bodyBottom - 23, 0xFFF5D89A);
        g.drawCenteredString(font, font.plainSubstrByWidth(subPorts, 120), (vpL + vpR) / 2, bodyBottom - 12, 0xFFD9B675);

        int rx = x + 138, rw = w - 146;
        int linkedServers = state.get("capacity").getAsInt();
        int fe = state.has("fe") ? state.get("fe").getAsInt() : 0;
        int feMax = state.has("feMax") ? Math.max(1, state.get("feMax").getAsInt()) : 64000;
        int drones = state.has("droneCount") ? state.get("droneCount").getAsInt() : 0;
        int droneMax = state.has("droneMax") ? Math.max(1, state.get("droneMax").getAsInt()) : 288;
        int droneBatch = state.has("droneBatch") ? state.get("droneBatch").getAsInt() : 0;
        int effRate = state.has("effectiveRate") ? state.get("effectiveRate").getAsInt() : 0;
        int craftingGrid = state.has("craftingGrid") ? state.get("craftingGrid").getAsInt() : 2;
        boolean androidActive = state.has("androidActive") && state.get("androidActive").getAsBoolean();
        String serverCoord = state.has("firstServerCoord") ? state.get("firstServerCoord").getAsString() : "";

        drawGauge(g, rx, bodyTop + 1, rw, tr("exec_gauge_link").getString(),
            linkedServers > 0 ? tr("exec_link_ok", serverCoord).getString() : tr("exec_link_none").getString(),
            linkedServers > 0 ? 1 : 0, 1, linkedServers > 0 ? 0xFF53D8FB : 0xFFE86A6A);
        drawGauge(g, rx, bodyTop + 18, rw, tr("gauge_fe").getString(), fe + "/" + feMax + " FE", fe, feMax, 0xFFF2C14E);
        drawGauge(g, rx, bodyTop + 35, rw, tr("gauge_drone").getString(),
            tr("gauge_drone_val", drones, droneMax, droneBatch, effRate).getString(), drones, droneMax, drones > 0 ? 0xFF4BE898 : 0xFFE86A6A);
        drawGauge(g, rx, bodyTop + 52, rw, tr("exec_gauge_craft").getString(),
            tr(craftingGrid >= 3 ? "exec_craft_3x3" : "exec_craft_2x2").getString(), craftingGrid, 3, 0xFFF2A65A);
        drawGauge(g, rx, bodyTop + 69, rw, tr("exec_gauge_android").getString(),
            tr(androidActive ? "exec_android_active" : "exec_android_standby").getString(), 1, 1, androidActive ? 0xFF6CF7B8 : 0xFF7CB8E8);

        g.drawString(font, tr("tools_fitted", state.has("toolCount") ? state.get("toolCount").getAsInt() : 0), rx, bodyTop + 88, 0xFFF2C97D, false);
    }

    private void renderOverviewTab(GuiGraphics g, int x, int y, int w, int h, float tick) {
        int bodyTop = y + 44, bodyBottom = y + h - 26;

        int vpL = x + 8, vpR = x + 132;
        g.fill(vpL, bodyTop, vpR, bodyBottom, 0xFF091018);
        g.fill(vpL, bodyTop, vpR, bodyTop + 1, 0xFF263E58);
        g.fill(vpL, bodyBottom - 1, vpR, bodyBottom, 0xFF263E58);

        int grade = state.get("grade").getAsInt();
        int renderGrade = Math.max(1, grade);
        float yaw = 216f + (float) Math.sin((age + tick) * 0.04) * 14f;
        float scale = switch (renderGrade) { case 3 -> 8.2f; case 2 -> 9.8f; default -> 12.6f; };
        MultiblockPreviewRenderer.renderStation(g, renderGrade, 4, (vpL + vpR) * 0.5f, (bodyTop + bodyBottom) * 0.5f - 4f, scale, yaw);

        String health = state.has("health") ? state.get("health").getAsString() : "";
        boolean healthy = grade > 0 && health.isEmpty();
        var statusBadge = hasRepair() ? StationRepairPanel.text("count", state.getAsJsonArray("repair").size()) :
            healthy ? tr("status_online") : Component.literal("▲ " + health);
        g.drawWordWrap(font, statusBadge, vpL + 4, bodyTop + 5, vpR - vpL - 8, healthy && !hasRepair() ? 0xFF5EE8A8 : 0xFFF5B855);
        if (hasRepair()) {
            clickBoxes.add(new ClickBox(vpL, bodyTop, vpR - vpL, 17, () -> showTelemetry = false));
        }

        boolean wireless = state.has("wireless") && state.get("wireless").getAsBoolean();
        int ifaces = state.has("interfaces") ? state.get("interfaces").getAsInt() : 0;
        int pPorts = state.has("powerPorts") ? state.get("powerPorts").getAsInt() : 0;
        int cPorts = state.has("coolantPorts") ? state.get("coolantPorts").getAsInt() : 0;
        int ePorts = state.has("exchangePorts") ? state.get("exchangePorts").getAsInt() : 0;
        String gradeLabel = grade > 0 ? tr("grade_form", grade).getString() : tr("grade_unbuilt").getString();
        String linkLabel = tr(wireless ? "wireless_tag" : "wired_tag").getString();
        String subTop = gradeLabel + " · " + linkLabel;
        String subPorts = tr("ports_summary", pPorts, cPorts, ePorts, ifaces).getString();
        g.drawCenteredString(font, font.plainSubstrByWidth(subTop, 120), (vpL + vpR) / 2, bodyBottom - 23, 0xFF9AD8F5);
        g.drawCenteredString(font, font.plainSubstrByWidth(subPorts, 120), (vpL + vpR) / 2, bodyBottom - 12, 0xFF7EC8E8);

        int rx = x + 138, rw = w - 146;
        int load = state.get("load").getAsInt(), cap = state.get("capacity").getAsInt();
        int fe = state.has("fe") ? state.get("fe").getAsInt() : 0;
        int feMax = state.has("feMax") ? Math.max(1, state.get("feMax").getAsInt()) : 64000;
        int feRate = state.has("feRate") ? state.get("feRate").getAsInt() : 80;
        int cold = state.has("coldMb") ? state.get("coldMb").getAsInt() : 0;
        int hot = state.has("hotMb") ? state.get("hotMb").getAsInt() : 0;
        int tankMax = state.has("tankMaxMb") ? Math.max(1, state.get("tankMaxMb").getAsInt()) : 8000;
        int waterRate = state.has("waterRate") ? state.get("waterRate").getAsInt() : 10;
        int execCount = state.has("executorCount") ? state.get("executorCount").getAsInt() : 0;
        int drones = state.has("droneCount") ? state.get("droneCount").getAsInt() : 0;

        drawGauge(g, rx, bodyTop + 1,  rw, tr("gauge_load").getString(), tr("gauge_load_val", load, cap, WorkstationRules.modelLoad(model())).getString(), load, Math.max(1, cap), 0xFF53D8FB);
        drawGauge(g, rx, bodyTop + 18, rw, tr("gauge_fe").getString(), fe + "/" + feMax + " FE (-" + feRate + "/s)", fe, feMax, 0xFFF2C14E);
        drawGauge(g, rx, bodyTop + 35, rw, tr("gauge_cold").getString(), cold + "/" + tankMax + " mB (-" + waterRate + "/s)", cold, tankMax, 0xFF4CA8FF);
        drawGauge(g, rx, bodyTop + 52, rw, tr("gauge_hot").getString(), hot + "/" + tankMax + " mB", hot, tankMax, hot * 10 > tankMax * 8 ? 0xFFF06A6A : 0xFFE89149);
        drawGauge(g, rx, bodyTop + 69, rw, tr("gauge_executor").getString(),
            tr("gauge_executor_val", execCount, drones).getString(), execCount > 0 ? 1 : 0, 1, execCount > 0 ? 0xFF4BE898 : 0xFFF2A65A);

        renderDelegationStatus(g, rx, bodyTop + 88, rw);

        int chipCount = state.has("chips") ? state.getAsJsonArray("chips").size() : 0;
        String baySummary = tr("bay_summary_v3", chipCount, execCount, drones, nodes().size()).getString();
        if (!hasRepair() && (message == null || message.isEmpty())) {
            g.drawString(font, font.plainSubstrByWidth(baySummary, w - 228), x + 10, y + h - 18, 0xFF9AC4E8, false);
        }
    }

    private void renderDelegationStatus(GuiGraphics g, int rx, int matrixTop, int rw) {
        boolean installed = isPortable() || (state.has("chips") && !state.getAsJsonArray("chips").isEmpty());
        g.drawString(font, tr(installed ? "delegation_ready" : "delegation_optional"), rx, matrixTop,
            installed ? 0xFF98F5C8 : 0xFFB8CFE8, false);
    }

    private void drawGauge(GuiGraphics g, int x, int y, int w, String label, String valText, int cur, int max, int barColor) {
        int labelWidth = font.width(label), valueWidth = font.width(valText);
        float scale = Math.min(1f, Math.max(1, w - 6) / (float) Math.max(1, labelWidth + valueWidth));
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, label, 0, 0, 0xFFC8DCF0, false);
        g.drawString(font, valText, (int) (w / scale) - valueWidth, 0, 0xFF9AB8D6, false);
        g.pose().popPose();
        g.fill(x, y + 9, x + w, y + 14, 0xFF091018);
        int fillW = max > 0 ? Math.clamp((int) ((long) w * cur / max), 0, w) : 0;
        if (fillW > 0) g.fill(x, y + 9, x + fillW, y + 14, barColor);
        g.fill(x, y + 9, x + w, y + 10, 0x44FFFFFF);
    }

    private JsonArray equipmentRows(String list, String field) {
        var rows = new JsonArray();
        if (!state.has(list)) return rows;
        for (var element : state.getAsJsonArray(list)) {
            var item = element.getAsJsonObject();
            String kind = item.has(field) ? item.get(field).getAsString() : "";
            boolean secondary = isExecutor() ? !kind.equals("tool") : kind.equals("chip");
            if (secondary == secondaryEquipment) rows.add(item);
        }
        return rows;
    }

    private void renderModulesTab(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
        var hint = tr(isExecutor() ? (secondaryEquipment ? "hardware_bay_hint" : "tool_bay_hint")
            : (secondaryEquipment ? "subagent_bay_hint" : "server_bay_hint"));
        if (!isExecutor() && state.has("recoverySlots") && state.get("recoverySlots").getAsInt() > 0)
            hint = tr("recover_equipment", state.get("recoverySlots").getAsInt());
        g.drawWordWrap(font, hint, x + 10, y + 84, w - 20, 0xFFAFCAE0);
        int listTop = y + 88 + font.wordWrapHeight(hint, w - 20), listBottom = y + h - 24;
        int colW = (w - 20) / 2;
        int leftColX = x + 8, rightColX = x + 12 + colW;
        boolean nearby = !state.has("nearby") || state.get("nearby").getAsBoolean();

        g.fill(leftColX, listTop, leftColX + colW, listBottom, 0xFF0A121B);
        g.fill(leftColX, listTop, leftColX + colW, listTop + 14, 0xFF162638);
        JsonArray installed = equipmentRows("installedModules", "zone");
        g.drawString(font, tr(isExecutor() ? "executor_equipment" : "server_equipment", installed.size()), leftColX + 5, listTop + 3, 0xFF8BE8C8, false);

        g.fill(rightColX, listTop, rightColX + colW, listBottom, 0xFF0A121B);
        g.fill(rightColX, listTop, rightColX + colW, listTop + 14, 0xFF162638);
        JsonArray backpack = equipmentRows("backpackModules", "kind");
        g.drawString(font, tr("backpack_header", backpack.size()), rightColX + 5, listTop + 3, 0xFF9AD4FF, false);

        int rowsVisible = Math.max(0, (listBottom - (listTop + 16)) / 20);
        installedScroll = Math.clamp(installedScroll, 0, Math.max(0, installed.size() - rowsVisible));
        backpackScroll = Math.clamp(backpackScroll, 0, Math.max(0, backpack.size() - rowsVisible));

        if (installed.isEmpty()) {
            g.drawCenteredString(font, tr("equipment_empty"), leftColX + colW / 2, (listTop + listBottom) / 2, 0xFF627992);
        } else {
            for (int i = 0; i < rowsVisible && installedScroll + i < installed.size(); i++) {
                JsonObject item = installed.get(installedScroll + i).getAsJsonObject();
                int ry = listTop + 16 + i * 20;
                int termSlot = item.get("slot").getAsInt();
                Long bayPos = item.has("bayPos") ? item.get("bayPos").getAsLong() : null;
                drawModuleRow(g, leftColX + 2, ry, colW - 4, item, tr(nearby ? "btn_unequip" : "btn_readonly").getString(), 0xFFDA7A67, mx, my,
                    nearby ? () -> request("remove_module", p -> {
                        p.addProperty("term_slot", termSlot);
                        if (bayPos != null) p.addProperty("bay_pos", bayPos);
                    }) : null);
            }
        }

        if (backpack.isEmpty()) {
            g.drawCenteredString(font, tr("backpack_empty"), rightColX + colW / 2, (listTop + listBottom) / 2, 0xFF627992);
        } else {
            for (int i = 0; i < rowsVisible && backpackScroll + i < backpack.size(); i++) {
                JsonObject item = backpack.get(backpackScroll + i).getAsJsonObject();
                int ry = listTop + 16 + i * 20;
                int invSlot = item.get("invSlot").getAsInt();
                drawModuleRow(g, rightColX + 2, ry, colW - 4, item, tr(nearby ? "btn_equip" : "btn_toofar").getString(), 0xFF52D19C, mx, my,
                    nearby ? () -> request("insert_module", p -> p.addProperty("inv_slot", invSlot)) : null);
            }
        }
    }

    private void drawModuleRow(GuiGraphics g, int x, int y, int w, JsonObject item,
                               String actionText, int actionColor, int mx, int my, Runnable onClick) {
        boolean hover = onClick != null && mx >= x && mx < x + w && my >= y && my < y + 18;
        g.fill(x, y, x + w, y + 18, hover ? 0xFF1B2E44 : 0xFF111C29);
        int count = item.has("count") ? item.get("count").getAsInt() : 1;
        ItemStack stack = stackOf(item.get("id").getAsString(), count);
        int maxDmg = item.has("maxDamage") ? item.get("maxDamage").getAsInt() : 0;
        int dmg = item.has("damage") ? item.get("damage").getAsInt() : 0;
        if (maxDmg > 0) stack.setDamageValue(dmg);
        g.renderItem(stack, x + 1, y + 1);
        if (count > 1) g.renderItemDecorations(font, stack, x + 1, y + 1);

        int btnW = font.width(actionText) + 8;
        String label = item.get("name").getAsString();
        if (count > 1) label += " ×" + count;
        if (item.has("model") && !item.get("model").getAsString().isEmpty()) {
            label += " [" + item.get("model").getAsString() + "]";
        } else if (maxDmg > 0) {
            label += " (" + (maxDmg - dmg) + "/" + maxDmg + ")";
        }
        g.drawString(font, font.plainSubstrByWidth(label, Math.max(24, w - 22 - btnW - 4)), x + 20, y + 5, 0xFFE2EEFA, false);

        int bx = x + w - btnW - 2;
        g.fill(bx, y + 3, bx + btnW, y + 15, hover ? 0xFF284360 : 0xFF162435);
        g.drawString(font, actionText, bx + 4, y + 5, onClick != null ? actionColor : 0xFF6B7F94, false);
        if (onClick != null) {
            clickBoxes.add(new ClickBox(x, y, w, 18, onClick));
        }
    }

    private void renderClusterTab(GuiGraphics g, int x, int y, int w, int h) {
        int bodyTop = y + 46;
        JsonArray arr = nodes();
        g.drawString(font, tr(isExecutor() ? "exec_links_header" : "cluster_header", arr.size(), model()), x + 10, bodyTop, 0xFF9AC8F0, false);

        int rowY = bodyTop + 14;
        for (int i = 0; i < Math.min(5, arr.size()); i++) {
            JsonObject n = arr.get(i).getAsJsonObject();
            boolean isSel = (i == selected);
            g.fill(x + 8, rowY, x + w - 8, rowY + 24, isSel ? 0xFF1A2E45 : 0xFF101B28);
            g.fill(x + 8, rowY, x + 11, rowY + 24, i == 0 ? 0xFFF5C85B : 0xFF4CA8FF);

            int ng = n.get("grade").getAsInt();
            boolean online = !n.has("online") || n.get("online").getAsBoolean();
            int weight = n.has("weight") ? n.get("weight").getAsInt() : (i == 0 ? 100 : Math.max(0, 100 - 20 * i));
            String rolePrefix = tr(i == 0 ? "node_primary" : "node_secondary").getString();
            String role = tr("node_role_line", rolePrefix, n.get("name").getAsString(), ng, weight).getString();
            g.drawString(font, role, x + 16, rowY + 3, online ? 0xFFEAF4FF : 0xFFE87A7A, false);

            int nFe = n.has("fe") ? n.get("fe").getAsInt() : 0;
            int nCold = n.has("coldMb") ? n.get("coldMb").getAsInt() : 0;
            int nHot = n.has("hotMb") ? n.get("hotMb").getAsInt() : 0;
            String onlineStr = tr(online ? "node_online" : "node_offline").getString();
            String tele = tr("node_telemetry_line", onlineStr, nFe, nCold, nHot).getString();
            g.drawString(font, tele, x + 16, rowY + 13, 0xFF8FB0CF, false);

            final int idx = i;
            clickBoxes.add(new ClickBox(x + 8, rowY, w - 16, 24, () -> selected = idx));
            rowY += 27;
        }
    }

    private void renderGuideTab(GuiGraphics g, int x, int y, int w, int h) {
        int textY = y + 48;
        for (String key : new String[]{"layout", "network", "costs"}) {
            var paragraph = tr(key);
            g.drawWordWrap(font, paragraph, x + 12, textY, w - 24, 0xFFD4E2F0);
            textY += font.wordWrapHeight(paragraph, w - 24) + 10;
        }
    }

    private static ItemStack stackOf(String id, int count) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl != null) {
            var found = BuiltInRegistries.ITEM.getOptional(rl);
            if (found.isPresent() && found.get() != Items.AIR) return new ItemStack(found.get(), count);
        }
        return new ItemStack(Items.IRON_INGOT, count);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (showingRepair() && repairPanel.click(mx, my)) return true;
            for (var box : clickBoxes) {
                if (box.contains(mx, my)) {
                    box.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horiz, double vert) {
        if (showingRepair() && repairPanel.scroll(mx, my, vert)) return true;
        if (tab == 1 && vert != 0) {
            int delta = vert > 0 ? -1 : 1;
            if (mx < left() + panelW() / 2.0) installedScroll = Math.max(0, installedScroll + delta);
            else backpackScroll = Math.max(0, backpackScroll + delta);
            return true;
        }
        return super.mouseScrolled(mx, my, horiz, vert);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}

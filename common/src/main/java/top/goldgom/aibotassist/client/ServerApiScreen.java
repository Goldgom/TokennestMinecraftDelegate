package top.goldgom.aibotassist.client;

import com.google.gson.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.*;
import net.minecraft.util.FormattedCharSequence;

/** Public mode display; only the server authorizes edits. Existing keys are never downloaded. */
public final class ServerApiScreen extends Screen implements ImeManagedScreen {
    private final Screen parent;
    private String mode = "independent", revision = "", base = "", model = "", key = "", concurrent = "4", interval = "0";
    private String group = "default", protocol = "chat";
    private EditBox groupBox;
    private EditBox baseBox, modelBox, keyBox, concurrentBox, intervalBox;
    private final InputMethodOverlay ime = new InputMethodOverlay();
    private boolean providerPage;
    private boolean canManage, loaded, loading, clearKey, keyConfigured;
    private Component status = tr("loading");
    private int panelLeft, panelRight, left, formWidth, start, row;

    public static Component tr(String key) {
        return Component.translatable("aibotassist.server_api." + key);
    }

    public ServerApiScreen(Screen parent) {
        super(tr("title"));
        this.parent = parent;
    }

    private void capture() {
        if (baseBox != null) {
            base = baseBox.getValue();
            model = modelBox.getValue();
            key = keyBox.getValue();
            concurrent = concurrentBox.getValue();
            interval = intervalBox.getValue();
            group = groupBox.getValue();
        }
    }

    @Override
    protected void init() {
        capture();
        ime.clearRegistrations();
        int panelWidth = Math.min(500, width - 16);
        panelLeft = (width - panelWidth) / 2;
        panelRight = panelLeft + panelWidth;
        formWidth = Math.min(460, panelWidth - 24);
        left = (width - formWidth) / 2;
        start = 54;
        row = Math.max(20, Math.min(25, (height - 122) / 5));

        addRenderableWidget(Button.builder(tr(mode), b -> {
            capture();
            mode = mode.equals("shared") ? "independent" : "shared";
            rebuildWidgets();
        }).bounds(left, 28, formWidth - 196, 20).build()).active = canManage && loaded;

        addRenderableWidget(Button.builder(tr(providerPage ? "basic" : "provider"), button -> {
            capture();
            providerPage = !providerPage;
            rebuildWidgets();
        }).bounds(left + formWidth - 192, 28, 92, 20).build());

        addRenderableWidget(Button.builder(tr("refresh"), b -> refresh())
            .bounds(left + formWidth - 96, 28, 96, 20).build());

        int label = Math.min(124, formWidth / 3);
        int fieldLeft = left + label;
        int fieldWidth = formWidth - label;

        baseBox = field(fieldLeft, start, fieldWidth, base, 1000);
        baseBox.setHint(Component.literal("https://openai.goldgom.top/v1"));
        modelBox = field(fieldLeft, start + row, fieldWidth, model, 100);
        keyBox = field(fieldLeft, start + row * 2, fieldWidth - 60, key, 4096);
        keyBox.setFormatter((text, offset) -> FormattedCharSequence.forward("•".repeat(text.length()), Style.EMPTY));

        Button clearButton = addRenderableWidget(Button.builder(tr("clear_key"), b -> {
            clearKey = !clearKey;
            key = "";
            keyBox.setValue("");
            status = tr(clearKey ? "key_cleared_on_save" : "key_retained");
        }).bounds(left + formWidth - 56, start + row * 2, 56, 20).build());
        clearButton.active = canManage;
        clearButton.visible = !providerPage;

        concurrentBox = field(fieldLeft, start + row * 3, fieldWidth, concurrent, 2);
        intervalBox = field(fieldLeft, start + row * 4, fieldWidth, interval, 2);
        groupBox = field(fieldLeft, start, fieldWidth, group, 64);

        Button protocolButton = addRenderableWidget(Button.builder(Component.literal("API: " + protocol), button -> {
            protocol = protocol.equals("chat") ? "responses" : "chat";
            button.setMessage(Component.literal("API: " + protocol));
        }).bounds(left, start + 28, formWidth, 20).build());
        protocolButton.active = canManage;
        protocolButton.visible = providerPage;

        groupBox.visible = providerPage;
        for (var e : new EditBox[]{baseBox, modelBox, keyBox, concurrentBox, intervalBox}) e.visible = !providerPage;
        for (var e : new EditBox[]{concurrentBox, intervalBox}) e.setFilter(value -> value.matches("[0-9]*"));

        addRenderableWidget(Button.builder(tr("save"), b -> save())
            .bounds(left, height - 28, formWidth / 2 - 3, 20).build()).active = canManage && loaded;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(left + formWidth / 2 + 3, height - 28, formWidth / 2 - 3, 20).build());

        if (!loaded && !loading) refresh();
    }

    private EditBox field(int x, int y, int w, String value, int max) {
        var e = new EditBox(font, x, y, w, 20, Component.empty());
        e.setMaxLength(max);
        e.setValue(value);
        e.setEditable(canManage);
        ime.register(e, true);
        return addRenderableWidget(e);
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        status = tr("loading");
        ClientServerApi.refresh().whenComplete((data, error) -> minecraft.execute(() -> {
            loading = false;
            if (minecraft.screen != this) return;
            if (error != null) {
                status = tr("load_failed");
                return;
            }
            mode = data.get("mode").getAsString();
            revision = data.get("revision").getAsString();
            canManage = data.get("can_manage").getAsBoolean();
            loaded = true;
            if (canManage) {
                group = data.has("group") ? data.get("group").getAsString() : "default";
                protocol = data.has("model_protocol") ? data.get("model_protocol").getAsString() : "chat";
                base = data.get("base_url").getAsString();
                model = data.get("configured_model").getAsString();
                keyConfigured = data.get("key_configured").getAsBoolean();
                concurrent = data.get("max_concurrent").getAsString();
                interval = data.get("player_interval_seconds").getAsString();
            } else {
                model = data.get("model").getAsString();
                keyConfigured = mode.equals("shared") && data.get("ready").getAsBoolean();
            }
            key = "";
            clearKey = false;
            baseBox = null;
            status = tr(canManage ? "admin_hint" : "player_hint");
            rebuildWidgets();
            if (data.has("config_error") && !data.get("config_error").getAsString().isBlank()) {
                status = Component.literal(data.get("config_error").getAsString());
            }
        }));
    }

    private void save() {
        capture();
        base = AiConnection.normalizeBaseUrl(base);
        if (baseBox != null) baseBox.setValue(base);
        JsonObject data = new JsonObject();
        try {
            data.addProperty("group", group.trim());
            data.addProperty("model_protocol", protocol);
            data.addProperty("mode", mode);
            data.addProperty("base_url", base);
            data.addProperty("model", model.trim());
            data.addProperty("api_key", key);
            data.addProperty("clear_key", clearKey);
            data.addProperty("max_concurrent", Integer.parseInt(concurrent));
            data.addProperty("player_interval_seconds", Integer.parseInt(interval));
        } catch (Exception e) {
            status = tr("invalid");
            return;
        }
        status = tr("saving");
        ClientServerApi.configure(data, revision).whenComplete((saved, error) -> minecraft.execute(() -> {
            if (minecraft.screen != this) return;
            key = "";
            if (keyBox != null) keyBox.setValue("");
            if (error != null) {
                Throwable cause = error;
                while (cause.getCause() != null) cause = cause.getCause();
                status = cause instanceof ClientServerApi.Failure ? Component.literal(cause.getMessage()) : tr("save_failed");
                return;
            }
            revision = saved.get("revision").getAsString();
            keyConfigured = saved.get("key_configured").getAsBoolean();
            clearKey = false;
            status = tr("saved");
        }));
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.renderBackground(graphics, mouseX, mouseY, delta);
        AgentUi.drawPanel(graphics, panelLeft, 6, panelRight, height - 6);
    }

    @Override
    public void render(GuiGraphics g, int x, int y, float dt) {
        super.render(g, x, y, dt);
        g.drawCenteredString(font, title, width / 2, 13, AgentUi.TEXT_PRIMARY);
        String[] labels = providerPage ? new String[]{"group"} : new String[]{"base", "model", "key", "concurrent", "interval"};
        for (int i = 0; i < labels.length; i++) {
            g.drawString(font, tr(labels[i]), left, start + row * i + 6, AgentUi.TEXT_PRIMARY);
        }
        if (providerPage) {
            g.drawWordWrap(font, tr("provider_hint"), left, start + 56, formWidth, AgentUi.TEXT_MUTED);
        }
        Component hint = tr(keyConfigured && !clearKey ? "key_present" : "key_missing");
        int hintColor = keyConfigured && !clearKey ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER;
        g.fill(left, height - 52, left + 4, height - 34, hintColor);
        g.drawWordWrap(font, hint.copy().append(" · ").append(status), left + 8, height - 51, formWidth - 8, AgentUi.TEXT_MUTED);
        ime.render(g, font, width, height, x, y, getFocused());
    }

    @Override
    public void removed() {
        ime.onScreenRemoved();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        key = "";
        if (keyBox != null) keyBox.setValue("");
        minecraft.setScreen(parent);
    }
}

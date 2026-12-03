package top.goldgom.aibotassist.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import top.goldgom.aibotassist.AIBotAssist;

/**
 * Dedicated standalone screen for adding or editing a Custom OpenAI-compatible API provider profile.
 */
public final class CustomApiConnectScreen extends Screen implements ImeManagedScreen {
    private final Screen parent;
    private final InputMethodOverlay ime = new InputMethodOverlay();
    private final boolean editingExisting;
    private final ClientSettings.ProviderProfile draft;

    private String pendingKey = "";
    private EditBox labelField, baseUrlField, keyField, modelField, proxyField;
    private int panelLeft, panelRight, left, formWidth;
    private int formStartY, rowStep, rowH;
    private Component status;

    private static Component tr(String key, Object... args) {
        return Component.translatable("aibotassist.connect." + key, args);
    }

    public CustomApiConnectScreen(Screen parent, String providerIdOrNull) {
        super(tr(providerIdOrNull == null ? "custom_add_title" : "custom_edit_title"));
        this.parent = parent;
        ClientSettings.ProviderProfile existing = providerIdOrNull == null
            ? null
            : ClientMod.settings.findProvider(providerIdOrNull);
        if (existing != null && !existing.isTokenNest()) {
            this.editingExisting = true;
            this.draft = existing.copy();
        } else {
            this.editingExisting = false;
            this.draft = new ClientSettings.ProviderProfile();
            this.draft.id = ClientSettings.newCustomProviderId();
            this.draft.kind = "custom";
            this.draft.label = "";
            this.draft.baseUrl = "";
            this.draft.model = "";
            this.draft.group = "default";
            this.draft.modelProtocol = "auto";
            this.draft.reasoningEffort = "default";
            this.draft.proxy = "";
            this.draft.clientId = "";
        }
        this.status = tr("custom_hint");
    }

    private void captureFields() {
        if (labelField != null) draft.label = labelField.getValue().trim();
        if (baseUrlField != null) draft.baseUrl = baseUrlField.getValue().trim();
        if (keyField != null) pendingKey = keyField.getValue();
        if (modelField != null) draft.model = modelField.getValue().trim();
        if (proxyField != null) draft.proxy = proxyField.getValue().trim();
    }

    private boolean hasSavedKey() {
        if (draft.baseUrl == null || draft.baseUrl.isBlank()) return false;
        return ClientMod.connection.inspectSavedAuth(ClientMod.currentUserIdentity(), draft) != AiConnection.SavedAuthKind.NONE;
    }

    @Override
    protected void init() {
        ime.flushActiveCompositionToBox();
        captureFields();
        ime.clearRegistrations();

        int panelWidth = Math.min(520, width - 16);
        panelLeft = (width - panelWidth) / 2;
        panelRight = panelLeft + panelWidth;
        formWidth = Math.min(484, panelWidth - 24);
        left = (width - formWidth) / 2;

        boolean compact = height < 276;
        rowH = compact ? 17 : 18;
        formStartY = compact ? 30 : 34;
        int availH = Math.max(114, (height - 52) - formStartY);
        rowStep = Math.max(compact ? 20 : 21, Math.min(25, availH / 6));

        boolean shared = ClientServerApi.shared();
        boolean keyAlreadySaved = hasSavedKey();

        // Top-right button to open multi-provider Connection Hub (unless already coming from there)
        if (!(parent instanceof ConnectionConfigScreen)) {
            int hubW = Math.min(92, font.width(tr("open_hub")) + 14);
            addRenderableWidget(Button.builder(tr("open_hub"), b -> {
                captureFields();
                minecraft.setScreen(new ConnectionConfigScreen(parent));
            }).bounds(panelRight - hubW - 8, 10, hubW, 16).build());
        }

        int labelW = Math.min(108, formWidth / 3);
        int pickerW = 74;

        // Row 0: Provider Label + [IME Pill]
        int y0 = formStartY;
        int pillW = 26;
        labelField = new EditBox(font, left + labelW, y0, formWidth - labelW - pillW - 3, rowH, tr("provider_name"));
        labelField.setMaxLength(40);
        labelField.setValue(draft.label);
        labelField.setHint(tr("provider_name_hint"));
        labelField.setEditable(!shared);
        ime.register(labelField, false);
        ime.setModePillBounds(left + formWidth - pillW, y0, pillW, rowH);
        addRenderableWidget(labelField);

        // Row 1: API /v1 Base URL
        int y1 = formStartY + rowStep;
        baseUrlField = new EditBox(font, left + labelW, y1, formWidth - labelW, rowH,
            Component.translatable("aibotassist.settings.base"));
        baseUrlField.setMaxLength(250);
        baseUrlField.setValue(draft.baseUrl);
        baseUrlField.setHint(Component.literal("https://api.deepseek.com/v1"));
        baseUrlField.setEditable(!shared);
        ime.register(baseUrlField, true);
        addRenderableWidget(baseUrlField);

        // Row 2: API Key + optional [Clear] button if a key is already saved
        int y2 = formStartY + rowStep * 2;
        int clearKeyW = keyAlreadySaved ? 48 : 0;
        keyField = new EditBox(font, left + labelW, y2, formWidth - labelW - (clearKeyW > 0 ? clearKeyW + 4 : 0), rowH,
            Component.translatable("aibotassist.settings.key"));
        keyField.setMaxLength(512);
        keyField.setValue(pendingKey);
        keyField.setHint(keyAlreadySaved
            ? Component.translatable("aibotassist.settings.key_placeholder")
            : tr("custom_key_hint"));
        keyField.setFormatter((text, offset) -> FormattedCharSequence.forward("•".repeat(text.length()), Style.EMPTY));
        keyField.setEditable(!shared);
        ime.register(keyField, true);
        addRenderableWidget(keyField);

        if (clearKeyW > 0) {
            Button clearKeyBtn = addRenderableWidget(Button.builder(
                Component.translatable("aibotassist.server_api.clear_key"),
                b -> {
                    ClientMod.connection.deleteProviderCredentials(ClientMod.currentUserIdentity(), draft);
                    pendingKey = "";
                    if (keyField != null) keyField.setValue("");
                    status = Component.translatable("aibotassist.settings.cleared");
                    rebuildWidgets();
                }
            ).bounds(left + formWidth - clearKeyW, y2, clearKeyW, rowH).build());
            clearKeyBtn.active = !shared;
        }

        // Row 3: Model ID + [Fetch Models]
        int y3 = formStartY + rowStep * 3;
        modelField = new EditBox(font, left + labelW, y3, formWidth - labelW - pickerW - 4, rowH,
            Component.translatable("aibotassist.settings.model"));
        modelField.setMaxLength(100);
        modelField.setValue(draft.model);
        modelField.setHint(tr("custom_model_hint"));
        modelField.setEditable(!shared);
        ime.register(modelField, true);
        addRenderableWidget(modelField);

        Button fetchModelsBtn = addRenderableWidget(Button.builder(
            Component.translatable("aibotassist.settings.models"),
            this::handleFetchModels
        ).bounds(left + formWidth - pickerW, y3, pickerW, rowH).build());
        fetchModelsBtn.active = !shared;

        // Row 4: HTTP Proxy (optional)
        int y4 = formStartY + rowStep * 4;
        proxyField = new EditBox(font, left + labelW, y4, formWidth - labelW, rowH,
            Component.translatable("aibotassist.settings.proxy"));
        proxyField.setMaxLength(200);
        proxyField.setValue(draft.proxy);
        proxyField.setHint(Component.literal("http://127.0.0.1:7890"));
        proxyField.setEditable(!shared);
        ime.register(proxyField, true);
        addRenderableWidget(proxyField);

        // Row 5: Protocol & Reasoning Effort side-by-side
        int y5 = formStartY + rowStep * 5;
        int halfW = (formWidth - 6) / 2;
        Button protoBtn = addRenderableWidget(Button.builder(protocolLabel(), b -> {
            draft.modelProtocol = switch (draft.modelProtocol) {
                case "auto" -> "chat";
                case "chat" -> "responses";
                default -> "auto";
            };
            b.setMessage(protocolLabel());
        }).bounds(left, y5, halfW, rowH).build());
        protoBtn.active = !shared;

        Button effortBtn = addRenderableWidget(Button.builder(effortLabel(), b -> {
            draft.reasoningEffort = switch (draft.reasoningEffort) {
                case "low" -> "medium";
                case "medium" -> "high";
                case "high" -> "default";
                default -> "low";
            };
            b.setMessage(effortLabel());
        }).bounds(left + halfW + 6, y5, formWidth - halfW - 6, rowH).build());
        effortBtn.active = !shared;

        // Bottom: [Test API] | [Save & Enable] | [Back]
        int bottomY = height - 25;
        int thirdW = (formWidth - 8) / 3;
        addRenderableWidget(Button.builder(Component.translatable("aibotassist.settings.test_conn"), this::handleTestConnection)
            .bounds(left, bottomY, thirdW, 18).build()).active = !shared;

        addRenderableWidget(Button.builder(tr("save_and_use"), b -> {
            if (!saveAndActivate()) return;
            onClose();
        }).bounds(left + thirdW + 4, bottomY, thirdW, 18).build()).active = !shared;

        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(left + (thirdW + 4) * 2, bottomY, formWidth - (thirdW + 4) * 2, 18).build());

        if (!editingExisting && draft.baseUrl.isEmpty()) {
            setInitialFocus(baseUrlField);
        }
    }

    private Component protocolLabel() {
        return tr("protocol_short", draft.modelProtocol);
    }

    private Component effortLabel() {
        return tr("effort_short", draft.reasoningEffort);
    }

    private boolean saveAndActivate() {
        ime.flushActiveCompositionToBox();
        captureFields();
        String normalizedUrl = AiConnection.normalizeBaseUrl(draft.baseUrl);
        if (normalizedUrl.isEmpty()) {
            status = tr("err_missing_url");
            return false;
        }
        if (TokenNestOAuth.API_BASE.equals(normalizedUrl)) {
            // Keep TokenNest dedicated to its own profile to avoid duplicate TokenNest entries
            status = tr("err_use_tokennest_page");
            return false;
        }
        draft.baseUrl = normalizedUrl;
        if (baseUrlField != null) baseUrlField.setValue(normalizedUrl);

        if (draft.label == null || draft.label.isBlank()) {
            draft.label = ClientSettings.inferProviderLabel(normalizedUrl);
            if (labelField != null) labelField.setValue(draft.label);
        }

        try {
            draft.kind = "custom";
            draft.clientId = "";
            draft.normalizeAndValidate();

            if (!pendingKey.trim().isEmpty()) {
                ClientMod.connection.saveProviderApiKey(ClientMod.currentUserIdentity(), draft, pendingKey);
                pendingKey = "";
                if (keyField != null) keyField.setValue("");
            } else if (!hasSavedKey()) {
                status = tr("err_missing_key");
                return false;
            }

            ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
            next.upsertProvider(draft, true);
            next.save();
            ClientMod.settings = next;
            ClientMod.rebindActiveConnection();
            status = tr("activated_provider", draft.label);
            return true;
        } catch (IllegalArgumentException invalid) {
            status = Component.literal(invalid.getMessage() == null
                ? Component.translatable("aibotassist.settings.error").getString()
                : invalid.getMessage());
            return false;
        } catch (Exception e) {
            status = Component.translatable("aibotassist.settings.error");
            return false;
        }
    }

    private void handleFetchModels(Button button) {
        if (!saveAndActivate()) return;
        button.active = false;
        status = Component.translatable("aibotassist.settings.models_loading");
        ClientMod.loadModels(models -> {
            button.active = true;
            draft.model = ClientMod.settings.model;
            if (modelField != null) modelField.setValue(draft.model);
            if (minecraft.screen == this) {
                minecraft.setScreen(new ModelSelectionScreen(this, models, id -> {
                    draft.model = id;
                    if (modelField != null) modelField.setValue(id);
                    saveAndActivate();
                    minecraft.setScreen(this);
                }, true, draft.model));
            }
        }, error -> {
            button.active = true;
            status = Component.literal(error);
        });
    }

    private void handleTestConnection(Button button) {
        if (!saveAndActivate()) return;
        button.active = false;
        status = Component.translatable("aibotassist.settings.testing_conn");
        ClientMod.testConnection(probe -> {
            button.active = true;
            draft.model = ClientMod.settings.model;
            if (modelField != null) modelField.setValue(draft.model);
            status = probe.catalogSupported()
                ? Component.translatable("aibotassist.settings.test_ok", probe.latencyMs(), probe.modelCount(), probe.protocol())
                : Component.translatable("aibotassist.settings.test_ok_custom", probe.latencyMs(), probe.activeModel(), probe.protocol());
            rebuildWidgets();
        }, err -> {
            button.active = true;
            status = Component.literal(err);
        });
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.renderBackground(g, mouseX, mouseY, delta);
        AgentUi.drawPanel(g, panelLeft, 6, panelRight, height - 6);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        super.render(g, mx, my, dt);

        boolean keyOk = hasSavedKey();
        AgentUi.drawBrandLogo(g, left, 10, 1, keyOk ? AgentUi.BrandState.READY : AgentUi.BrandState.EMBLEM);
        g.drawString(font, title, left + 20, 14, AgentUi.TEXT_PRIMARY);

        if (editingExisting && !draft.label.isBlank()) {
            int badgeX = left + 26 + font.width(title);
            int rightLimit = (parent instanceof ConnectionConfigScreen) ? (panelRight - 10) : (panelRight - 108);
            if (badgeX + 44 < rightLimit) {
                AgentUi.drawBadgeClipped(g, draft.label, badgeX, 12, rightLimit - badgeX, 0x6616283C, 0xFF9AD8FF, false);
            }
        }

        int textOffsetY = Math.max(4, (rowH - 8) / 2);
        g.drawString(font, tr("provider_name"), left, formStartY + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, Component.translatable("aibotassist.settings.base"), left, formStartY + rowStep + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, Component.translatable("aibotassist.settings.key"), left, formStartY + rowStep * 2 + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, Component.translatable("aibotassist.settings.model"), left, formStartY + rowStep * 3 + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, Component.translatable("aibotassist.settings.proxy"), left, formStartY + rowStep * 4 + textOffsetY, AgentUi.TEXT_PRIMARY);

        int statusY = height - 45;
        int barColor = (keyOk && !draft.model.isBlank()) ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER;
        g.fill(left, statusY, left + 3, statusY + 15, barColor);
        AgentUi.drawClipped(g, status, left + 7, statusY + 3, formWidth - 7, AgentUi.TEXT_MUTED);

        ime.render(g, font, width, height, mx, my, getFocused());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ime.onMouseClicked(getFocused(), mouseX, mouseY, button, () -> {
            if (labelField != null) setFocused(labelField);
        })) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (ime.onKeyPressed(getFocused(), key, scan, modifiers)) return true;
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if (ime.onKeyReleased(getFocused(), key, scan, modifiers)) return true;
        return super.keyReleased(key, scan, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (ime.onCharTyped(getFocused(), codePoint, modifiers)) return true;
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (ime.onMouseScrolled(mouseX, mouseY, vertical)) return true;
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void removed() {
        ime.onScreenRemoved();
        super.removed();
    }

    @Override
    public void onClose() {
        pendingKey = "";
        if (keyField != null) keyField.setValue("");
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}

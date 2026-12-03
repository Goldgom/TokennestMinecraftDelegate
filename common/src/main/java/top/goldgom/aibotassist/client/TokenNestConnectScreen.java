package top.goldgom.aibotassist.client;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import top.goldgom.aibotassist.AIBotAssist;

/**
 * Dedicated standalone configuration & PKCE sign-in screen for TokenNest.
 */
public final class TokenNestConnectScreen extends Screen implements ImeManagedScreen {
    private final Screen parent;
    private final InputMethodOverlay ime = new InputMethodOverlay();
    private final ClientSettings.ProviderProfile draft;

    private String pendingKey = "";
    private EditBox groupField, modelField, keyField, proxyField;
    private int panelLeft, panelRight, left, formWidth;
    private int authRowY, formStartY, rowStep, rowH;
    private boolean lastLoginPending;
    private Component status;

    private static Component tr(String key, Object... args) {
        return Component.translatable("aibotassist.connect." + key, args);
    }

    public TokenNestConnectScreen(Screen parent) {
        super(tr("tokennest_title"));
        this.parent = parent;
        this.draft = ClientMod.settings.tokenNestProvider().copy();
        this.status = tr("tokennest_hint");
    }

    private void captureFields() {
        if (groupField != null) draft.group = groupField.getValue().trim();
        if (modelField != null) draft.model = modelField.getValue().trim();
        if (keyField != null) pendingKey = keyField.getValue();
        if (proxyField != null) draft.proxy = proxyField.getValue().trim();
    }

    private AiConnection.SavedAuthKind savedAuthKind() {
        return ClientMod.connection.inspectSavedAuth(ClientMod.currentUserIdentity(), draft);
    }

    @Override
    protected void init() {
        lastLoginPending = ClientMod.connection.loginPending();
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
        authRowY = compact ? 30 : 44;
        formStartY = authRowY + rowH + (compact ? 7 : 12);
        int availFormH = Math.max(96, (height - 52) - formStartY);
        rowStep = Math.max(compact ? 19 : 21, Math.min(25, availFormH / 5));

        boolean shared = ClientServerApi.shared();
        boolean pending = ClientMod.connection.loginPending();
        AiConnection.SavedAuthKind authKind = savedAuthKind();

        // Top-right button to open multi-provider Connection Hub (unless parent is already ConnectionConfigScreen)
        if (!(parent instanceof ConnectionConfigScreen)) {
            int hubW = Math.min(92, font.width(tr("open_hub")) + 14);
            addRenderableWidget(Button.builder(tr("open_hub"), b -> {
                captureFields();
                minecraft.setScreen(new ConnectionConfigScreen(parent));
            }).bounds(panelRight - hubW - 8, 10, hubW, 16).build());
        }

        // Auth action row: [Browser OAuth Login] | [Test Connection] | [Clear Credentials]
        int thirdW = (formWidth - 8) / 3;
        Button oauthBtn = addRenderableWidget(Button.builder(
            Component.translatable("aibotassist.settings." + (pending ? "cancel_login" : "login")),
            b -> handleBrowserLogin()
        ).bounds(left, authRowY, thirdW, rowH).build());
        oauthBtn.active = !shared;

        Button testBtn = addRenderableWidget(Button.builder(
            Component.translatable("aibotassist.settings.test_conn"),
            this::handleTestConnection
        ).bounds(left + thirdW + 4, authRowY, thirdW, rowH).build());
        testBtn.active = !shared;

        Button clearBtn = addRenderableWidget(Button.builder(
            Component.translatable("aibotassist.settings.logout_short"),
            b -> {
                ClientMod.connection.cancelLogin();
                ClientMod.connection.deleteProviderCredentials(ClientMod.currentUserIdentity(), draft);
                pendingKey = "";
                if (keyField != null) keyField.setValue("");
                status = Component.translatable("aibotassist.settings.cleared");
                rebuildWidgets();
            }
        ).bounds(left + (thirdW + 4) * 2, authRowY, formWidth - (thirdW + 4) * 2, rowH).build());
        clearBtn.active = !shared && (authKind != AiConnection.SavedAuthKind.NONE || pending);

        int labelW = Math.min(108, formWidth / 3);
        int pickerW = 74;

        // Row 0: TokenNest Group + [Select Group]
        int y0 = formStartY;
        groupField = new EditBox(font, left + labelW, y0, formWidth - labelW - pickerW - 4, rowH,
            Component.translatable("aibotassist.settings.group"));
        groupField.setMaxLength(64);
        groupField.setValue(draft.group.isBlank() ? "default" : draft.group);
        groupField.setEditable(!shared);
        ime.register(groupField, true);
        addRenderableWidget(groupField);

        Button groupsBtn = addRenderableWidget(Button.builder(
            Component.translatable("aibotassist.settings.groups"),
            this::handlePickGroup
        ).bounds(left + formWidth - pickerW, y0, pickerW, rowH).build());
        groupsBtn.active = !shared;

        // Row 1: Model ID + [Select Model]
        int y1 = formStartY + rowStep;
        modelField = new EditBox(font, left + labelW, y1, formWidth - labelW - pickerW - 4, rowH,
            Component.translatable("aibotassist.settings.model"));
        modelField.setMaxLength(100);
        modelField.setValue(draft.model);
        modelField.setHint(tr("model_hint"));
        modelField.setEditable(!shared);
        ime.register(modelField, true);
        addRenderableWidget(modelField);

        Button modelsBtn = addRenderableWidget(Button.builder(
            Component.translatable("aibotassist.settings.models"),
            this::handlePickModel
        ).bounds(left + formWidth - pickerW, y1, pickerW, rowH).build());
        modelsBtn.active = !shared;

        // Row 2: Optional API Key fallback
        int y2 = formStartY + rowStep * 2;
        keyField = new EditBox(font, left + labelW, y2, formWidth - labelW, rowH, tr("optional_key"));
        keyField.setMaxLength(512);
        keyField.setValue(pendingKey);
        keyField.setHint(authKind == AiConnection.SavedAuthKind.OAUTH
            ? tr("oauth_active_key_hint")
            : authKind == AiConnection.SavedAuthKind.API_KEY
                ? Component.translatable("aibotassist.settings.key_placeholder")
                : tr("tokennest_key_hint"));
        keyField.setFormatter((text, offset) -> FormattedCharSequence.forward("•".repeat(text.length()), Style.EMPTY));
        keyField.setEditable(!shared);
        ime.register(keyField, true);
        addRenderableWidget(keyField);

        // Row 3: Optional HTTP Proxy
        int y3 = formStartY + rowStep * 3;
        proxyField = new EditBox(font, left + labelW, y3, formWidth - labelW, rowH,
            Component.translatable("aibotassist.settings.proxy"));
        proxyField.setMaxLength(200);
        proxyField.setValue(draft.proxy);
        proxyField.setHint(Component.literal("http://127.0.0.1:7890"));
        proxyField.setEditable(!shared);
        ime.register(proxyField, true);
        addRenderableWidget(proxyField);

        // Row 4: Protocol & Reasoning Effort side-by-side
        int y4 = formStartY + rowStep * 4;
        int halfW = (formWidth - 6) / 2;
        Button protoBtn = addRenderableWidget(Button.builder(protocolLabel(), b -> {
            draft.modelProtocol = switch (draft.modelProtocol) {
                case "auto" -> "chat";
                case "chat" -> "responses";
                default -> "auto";
            };
            b.setMessage(protocolLabel());
        }).bounds(left, y4, halfW, rowH).build());
        protoBtn.active = !shared;

        Button effortBtn = addRenderableWidget(Button.builder(effortLabel(), b -> {
            draft.reasoningEffort = switch (draft.reasoningEffort) {
                case "low" -> "medium";
                case "medium" -> "high";
                case "high" -> "default";
                default -> "low";
            };
            b.setMessage(effortLabel());
        }).bounds(left + halfW + 6, y4, formWidth - halfW - 6, rowH).build());
        effortBtn.active = !shared;

        // Bottom: [Save & Use TokenNest] | [Back]
        int bottomY = height - 25;
        addRenderableWidget(Button.builder(tr("save_and_use"), b -> {
            if (!saveAndActivate()) return;
            onClose();
        }).bounds(left, bottomY, halfW, 18).build()).active = !shared;

        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(left + halfW + 6, bottomY, formWidth - halfW - 6, 18).build());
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
        try {
            draft.id = ClientSettings.TOKENNEST_PROVIDER_ID;
            draft.kind = "tokennest";
            draft.label = "TokenNest";
            draft.baseUrl = TokenNestOAuth.API_BASE;
            if (draft.group == null || draft.group.isBlank()) draft.group = "default";
            draft.normalizeAndValidate();

            ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
            next.upsertProvider(draft, true);
            next.save();
            ClientMod.settings = next;

            if (!pendingKey.isBlank()) {
                ClientMod.connection.saveProviderApiKey(ClientMod.currentUserIdentity(), draft, pendingKey);
                pendingKey = "";
                if (keyField != null) keyField.setValue("");
            }
            ClientMod.rebindActiveConnection();
            status = tr("activated_provider", draft.label);
            return true;
        } catch (Exception e) {
            status = Component.translatable("aibotassist.settings.error");
            return false;
        }
    }

    private void handleBrowserLogin() {
        if (ClientMod.connection.loginPending()) {
            ClientMod.connection.cancelLogin();
            status = Component.translatable("aibotassist.settings.auth_cancelled");
            rebuildWidgets();
            return;
        }
        pendingKey = "";
        if (keyField != null) keyField.setValue("");
        if (!saveAndActivate()) return;
        try {
            ClientMod.rebindActiveConnection();
            Util.getPlatform().openUri(ClientMod.connection.login(ClientMod.settings, message ->
                minecraft.execute(() -> {
                    status = Component.literal(message);
                    ClientMod.say(message);
                    if (minecraft.screen == this) rebuildWidgets();
                }), () -> minecraft.execute(() -> {
                status = Component.translatable("aibotassist.settings.models_loading");
                ClientMod.loadModels(models -> {
                    draft.model = ClientMod.settings.model;
                    if (modelField != null) modelField.setValue(draft.model);
                    status = Component.translatable("aibotassist.settings.model_ready").copy().append(ClientMod.settings.model);
                    ClientMod.say(status.getString());
                    if (minecraft.screen == this) rebuildWidgets();
                }, error -> {
                    status = Component.literal(error);
                    ClientMod.say(error);
                    if (minecraft.screen == this) rebuildWidgets();
                });
            })));
            status = Component.translatable("aibotassist.settings.auth_wait");
            rebuildWidgets();
        } catch (Exception e) {
            status = Component.translatable("aibotassist.settings.auth_error");
        }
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
        }, err -> {
            button.active = true;
            status = Component.literal(err);
        });
    }

    private void handlePickGroup(Button button) {
        if (!saveAndActivate()) return;
        button.active = false;
        status = Component.translatable("aibotassist.settings.groups_loading");
        ClientSettings snapshot = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
        long version = ClientMod.connection.sessionVersion();
        CompletableFuture.supplyAsync(() -> {
            try {
                return ClientMod.connection.listGroups(snapshot);
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }).whenComplete((groups, error) -> minecraft.execute(() -> {
            button.active = true;
            if (minecraft.screen != this) return;
            if (version != ClientMod.connection.sessionVersion() || error != null) {
                status = Component.translatable("aibotassist.settings.groups_error");
                return;
            }
            minecraft.setScreen(new ModelSelectionScreen(this, groups, id -> {
                draft.group = id;
                if (groupField != null) groupField.setValue(id);
                saveAndActivate();
                minecraft.setScreen(this);
            }, false, draft.group));
        }));
    }

    private void handlePickModel(Button button) {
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

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.renderBackground(g, mouseX, mouseY, delta);
        AgentUi.drawPanel(g, panelLeft, 6, panelRight, height - 6);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        super.render(g, mx, my, dt);

        // Brand logo + Title + Auth badge
        AgentUi.drawBrandLogo(g, left, 10, 1,
            savedAuthKind() != AiConnection.SavedAuthKind.NONE ? AgentUi.BrandState.READY : AgentUi.BrandState.EMBLEM);
        g.drawString(font, title, left + 20, 14, AgentUi.TEXT_PRIMARY);

        AiConnection.SavedAuthKind authKind = savedAuthKind();
        boolean pending = ClientMod.connection.loginPending();
        String badgeText = pending
            ? Component.translatable("aibotassist.settings.auth_pending").getString()
            : switch (authKind) {
                case OAUTH -> Component.translatable("aibotassist.settings.auth_logged_in").getString();
                case API_KEY -> Component.translatable("aibotassist.settings.auth_api_key").getString();
                case NONE -> Component.translatable("aibotassist.settings.auth_signed_out").getString();
            };
        int badgeFg = pending ? 0xFF7CCBFF
            : (authKind != AiConnection.SavedAuthKind.NONE ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER);
        int badgeX = left + 26 + font.width(title);
        int rightLimit = (parent instanceof ConnectionConfigScreen) ? (panelRight - 10) : (panelRight - 108);
        if (badgeX + 44 < rightLimit) {
            AgentUi.drawBadgeClipped(g, badgeText, badgeX, 12, rightLimit - badgeX, 0x6616283C, badgeFg, false);
        }

        if (authRowY >= 40) {
            AgentUi.drawClipped(g, Component.literal(TokenNestOAuth.API_BASE), left, 29, formWidth, AgentUi.TEXT_MUTED);
        }

        int textOffsetY = Math.max(4, (rowH - 8) / 2);
        g.drawString(font, Component.translatable("aibotassist.settings.group"), left, formStartY + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, Component.translatable("aibotassist.settings.model"), left, formStartY + rowStep + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, tr("optional_key"), left, formStartY + rowStep * 2 + textOffsetY, AgentUi.TEXT_PRIMARY);
        g.drawString(font, Component.translatable("aibotassist.settings.proxy"), left, formStartY + rowStep * 3 + textOffsetY, AgentUi.TEXT_PRIMARY);

        // Bottom status strip
        int statusY = height - 45;
        int barColor = authKind != AiConnection.SavedAuthKind.NONE ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER;
        g.fill(left, statusY, left + 3, statusY + 15, barColor);
        AgentUi.drawClipped(g, status, left + 7, statusY + 3, formWidth - 7, AgentUi.TEXT_MUTED);

        ime.render(g, font, width, height, mx, my, getFocused());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ime.onMouseClicked(getFocused(), mouseX, mouseY, button, null)) return true;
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
    public void tick() {
        super.tick();
        boolean nowPending = ClientMod.connection.loginPending();
        if (nowPending != lastLoginPending) {
            captureFields();
            rebuildWidgets();
        }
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

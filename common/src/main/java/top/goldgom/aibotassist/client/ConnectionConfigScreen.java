package top.goldgom.aibotassist.client;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.goldgom.aibotassist.AIBotAssist;

/**
 * Multi-provider Connection Configuration Hub:
 * View, switch, test, add, edit, and remove TokenNest and multiple Custom API providers.
 */
public final class ConnectionConfigScreen extends Screen implements ImeManagedScreen {
    private record VisibleRow(
        ClientSettings.ProviderProfile profile,
        int y,
        int buttonsLeft,
        boolean active,
        AiConnection.SavedAuthKind authKind
    ) {}

    private static final int CARD_H = 29;
    private static final int CARD_STEP = 32;

    private final Screen parent;
    private final List<VisibleRow> visibleRows = new ArrayList<>();
    private int panelLeft, panelRight, left, formWidth;
    private int page;
    private Component status;

    private static Component tr(String key, Object... args) {
        return Component.translatable("aibotassist.connect." + key, args);
    }

    public ConnectionConfigScreen(Screen parent) {
        super(tr("hub_title"));
        this.parent = parent;
        this.status = tr("hub_hint");
    }

    private List<ClientSettings.ProviderProfile> allProviders() {
        ClientMod.settings.ensureProvidersInitialized();
        return ClientMod.settings.providers;
    }

    private int listTop() {
        return ClientServerApi.shared() ? 74 : 54;
    }

    private int listBottom() {
        return height - 48;
    }

    private int rowsPerPage(int totalCount) {
        int avail = Math.max(CARD_STEP, listBottom() - listTop());
        int rawFit = Math.max(1, avail / CARD_STEP);
        if (totalCount > rawFit) {
            return Math.max(1, (avail - 18) / CARD_STEP);
        }
        return rawFit;
    }

    @Override
    protected void init() {
        visibleRows.clear();
        int panelWidth = Math.min(540, width - 16);
        panelLeft = (width - panelWidth) / 2;
        panelRight = panelLeft + panelWidth;
        formWidth = Math.min(504, panelWidth - 24);
        left = (width - formWidth) / 2;

        boolean shared = ClientServerApi.shared();

        // Top action bar: [Connect TokenNest] | [+ Add Custom API] | [OpenCode Free] | [Test Active]
        int thirdW = (formWidth - 12) / 4;
        addRenderableWidget(Button.builder(tr("btn_tokennest"), b ->
            minecraft.setScreen(new TokenNestConnectScreen(this))
        ).bounds(left, 30, thirdW, 18).build()).active = !shared;

        addRenderableWidget(Button.builder(tr("btn_add_custom"), b ->
            minecraft.setScreen(new CustomApiConnectScreen(this, null))
        ).bounds(left + thirdW + 4, 30, thirdW, 18).build()).active = !shared;

        addRenderableWidget(Button.builder(tr("btn_opencode"), b ->
            addOpenCodeFree()
        ).bounds(left + (thirdW + 4) * 2, 30, thirdW, 18).tooltip(Tooltip.create(tr("btn_opencode_tip"))).build()).active = !shared;

        addRenderableWidget(Button.builder(Component.translatable("aibotassist.settings.test_conn"), button -> {
            button.active = false;
            status = Component.translatable("aibotassist.settings.testing_conn");
            ClientMod.testConnection(probe -> {
                button.active = true;
                status = probe.catalogSupported()
                    ? Component.translatable("aibotassist.settings.test_ok", probe.latencyMs(), probe.modelCount(), probe.protocol())
                    : Component.translatable("aibotassist.settings.test_ok_custom", probe.latencyMs(), probe.activeModel(), probe.protocol());
                rebuildWidgets();
            }, err -> {
                button.active = true;
                status = Component.literal(err);
            });
        }).bounds(left + (thirdW + 4) * 3, 30, formWidth - (thirdW + 4) * 3, 18).build());

        if (shared) {
            int srvBtnW = Math.min(130, formWidth / 3);
            addRenderableWidget(Button.builder(ServerApiScreen.tr("title"), b ->
                minecraft.setScreen(new ServerApiScreen(this))
            ).bounds(left + formWidth - srvBtnW, 51, srvBtnW, 18).build());
        }

        List<ClientSettings.ProviderProfile> list = allProviders();
        int perPage = rowsPerPage(list.size());
        int totalPages = Math.max(1, (list.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, totalPages - 1));

        String activeId = ClientMod.settings.activeProvider().id;
        String userId = ClientMod.currentUserIdentity();
        int top = listTop();

        for (int r = 0; r < perPage && page * perPage + r < list.size(); r++) {
            ClientSettings.ProviderProfile p = list.get(page * perPage + r);
            int ry = top + r * CARD_STEP;
            boolean isActive = !shared && p.id.equals(activeId);
            AiConnection.SavedAuthKind auth = ClientMod.connection.inspectSavedAuth(userId, p);

            int delW = p.isTokenNest() ? 0 : 38;
            int editW = (p.isTokenNest() || p.isOpenCodeFree()) ? 0 : 38;
            int modelsW = p.isOpenCodeFree() ? 44 : 0;
            int useW = 46;
            int rightCursor = left + formWidth - 5;

            if (delW > 0) {
                rightCursor -= delW;
                final ClientSettings.ProviderProfile toRemove = p.copy();
                Button delBtn = addRenderableWidget(Button.builder(tr("row_delete"), b ->
                    handleDeleteProvider(toRemove)
                ).bounds(rightCursor, ry + 5, delW, 18).build());
                delBtn.active = !shared;
                rightCursor -= 3;
            }

            if (modelsW > 0) {
                rightCursor -= modelsW;
                final String modelProviderId = p.id;
                Button modelsBtn = addRenderableWidget(Button.builder(tr("row_models"), b ->
                    pickFreeModel(modelProviderId)
                ).bounds(rightCursor, ry + 5, modelsW, 18).build());
                modelsBtn.active = !shared;
                rightCursor -= 3;
            }

            rightCursor -= editW;
            final String editId = p.id;
            final boolean isTn = p.isTokenNest();
            if (editW > 0) {
                Button editBtn = addRenderableWidget(Button.builder(tr("row_edit"), b -> {
                    if (isTn) minecraft.setScreen(new TokenNestConnectScreen(this));
                    else minecraft.setScreen(new CustomApiConnectScreen(this, editId));
                }).bounds(rightCursor, ry + 5, editW, 18).build());
                editBtn.active = !shared;
                rightCursor -= 3;
            }

            rightCursor -= useW;
            final ClientSettings.ProviderProfile toActivate = p;
            Button useBtn = addRenderableWidget(Button.builder(
                tr(isActive ? "row_in_use" : "row_use"),
                b -> {
                    if (ClientMod.switchToProvider(toActivate.id)) {
                        AiConnection.SavedAuthKind afterAuth = ClientMod.connection.inspectSavedAuth(ClientMod.currentUserIdentity(), toActivate);
                        status = afterAuth == AiConnection.SavedAuthKind.NONE
                            ? tr("switched_need_auth", toActivate.label)
                            : tr("activated_provider", toActivate.label);
                        rebuildWidgets();
                    }
                }
            ).bounds(rightCursor, ry + 5, useW, 18).build());
            useBtn.active = !shared && !isActive;

            visibleRows.add(new VisibleRow(p, ry, rightCursor - 6, isActive, auth));
        }

        if (totalPages > 1) {
            int pagerY = top + perPage * CARD_STEP;
            Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                page = Math.max(0, page - 1);
                rebuildWidgets();
            }).bounds(left, pagerY, 34, 16).build());
            prev.active = page > 0;

            Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                page = Math.min(totalPages - 1, page + 1);
                rebuildWidgets();
            }).bounds(left + formWidth - 34, pagerY, 34, 16).build());
            next.active = page + 1 < totalPages;
        }

        addRenderableWidget(Button.builder(Component.translatable("aibotassist.settings.done"), b -> onClose())
            .bounds(left, height - 25, formWidth, 18).build());
    }

    private void handleDeleteProvider(ClientSettings.ProviderProfile target) {
        try {
            ClientMod.connection.deleteProviderCredentials(ClientMod.currentUserIdentity(), target);
            ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
            if (next.removeProvider(target.id)) {
                next.save();
                ClientMod.settings = next;
                ClientMod.rebindActiveConnection();
                status = tr("deleted_provider", target.label);
                rebuildWidgets();
            }
        } catch (Exception e) {
            status = Component.translatable("aibotassist.settings.clear_error");
        }
    }

    /** Adds (or re-activates) the anonymous OpenCode Zen free-tier provider. */
    private void addOpenCodeFree() {
        if (ClientMod.useOpenCodeFree()) {
            status = tr("added_opencode", OpenCodeZen.DEFAULT_MODEL);
            rebuildWidgets();
        } else {
            status = Component.translatable("aibotassist.settings.clear_error");
        }
    }

    /** Picks among the free models the anonymous Zen catalog currently serves. */
    private void pickFreeModel(String providerId) {
        ClientSettings.ProviderProfile profile = ClientMod.settings.findProvider(providerId);
        if (profile == null) return;
        if (!providerId.equals(ClientMod.settings.activeProviderId) && !ClientMod.switchToProvider(providerId)) {
            status = Component.translatable("aibotassist.settings.clear_error");
            return;
        }
        status = Component.translatable("aibotassist.settings.models_loading");
        rebuildWidgets();
        ClientMod.loadModels(models -> {
            if (minecraft.screen != this) return;
            minecraft.setScreen(new ModelSelectionScreen(this, models, id -> {
                ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
                next.model = id;
                next.syncTopLevelToActiveProvider();
                try {
                    next.save();
                    ClientMod.settings = next;
                    status = Component.translatable("aibotassist.settings.model_ready").copy().append(id);
                } catch (Exception e) {
                    status = Component.translatable("aibotassist.settings.clear_error");
                }
                minecraft.setScreen(this);
            }, true, profile.model));
        }, error -> {
            status = Component.literal(error);
            rebuildWidgets();
        });
    }

    private static String shortHost(ClientSettings.ProviderProfile p) {
        if (p.isTokenNest()) {
            return "openai.goldgom.top (" + (p.group == null || p.group.isBlank() ? "default" : p.group) + ")";
        }
        if (p.isOpenCodeFree()) {
            return "opencode.ai · free";
        }
        try {
            URI u = URI.create(p.baseUrl);
            if (u.getHost() != null) {
                return u.getPort() > 0 ? (u.getHost() + ":" + u.getPort()) : u.getHost();
            }
        } catch (Exception ignored) {}
        return p.baseUrl;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.renderBackground(g, mouseX, mouseY, delta);
        AgentUi.drawPanel(g, panelLeft, 6, panelRight, height - 6);
        // Draw provider row backgrounds BEFORE widgets so buttons sit cleanly on top
        for (VisibleRow row : visibleRows) {
            int y = row.y();
            boolean readyRow = row.authKind() != AiConnection.SavedAuthKind.NONE && !row.profile().model.isBlank();
            int bg = row.active() ? 0xC814273D : 0x940D1826;
            int border = row.active() ? 0x884EA8DE : 0x48324E6B;
            int stripe = row.active()
                ? (readyRow ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER)
                : (row.authKind() != AiConnection.SavedAuthKind.NONE ? AgentUi.ACCENT_BLUE : 0xFF4D6178);
            g.fill(left, y, left + formWidth, y + CARD_H, bg);
            g.fill(left, y, left + 2, y + CARD_H, stripe);
            g.fill(left + 2, y, left + formWidth, y + 1, border);
            g.fill(left + 2, y + CARD_H - 1, left + formWidth, y + CARD_H, border);
            g.fill(left + formWidth - 1, y + 1, left + formWidth, y + CARD_H - 1, border);
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        super.render(g, mx, my, dt);

        // Header: Brand logo + Title + Active summary badge
        AgentUi.drawBrandLogo(g, left, 10, 1, AgentUi.currentBrandState());
        g.drawString(font, title, left + 20, 14, AgentUi.TEXT_PRIMARY);

        int badgeX = left + 26 + font.width(title);
        int badgeMaxW = panelRight - 10 - badgeX;
        if (badgeMaxW >= 48) {
            int fg = AgentUi.isReady() ? AgentUi.ACCENT_GREEN
                : (AgentUi.isConnectionConfigured() ? 0xFF9AD8FF : AgentUi.ACCENT_AMBER);
            AgentUi.drawBadgeClipped(g, AgentUi.connectionBadgeText(), badgeX, 12, badgeMaxW, 0x6616283C, fg, false);
        }

        if (ClientServerApi.shared()) {
            String sharedMsg = ServerApiScreen.tr("shared_hint").getString() + " " + ClientServerApi.policy().model();
            AgentUi.drawClipped(g, Component.literal(sharedMsg), left, 55, Math.max(40, formWidth - 138), AgentUi.ACCENT_GREEN);
        }

        // Render text inside each provider card
        for (VisibleRow row : visibleRows) {
            ClientSettings.ProviderProfile p = row.profile();
            int y = row.y();
            int textMaxW = Math.max(40, row.buttonsLeft() - (left + 8));

            String kindTag = p.isTokenNest() ? "[TokenNest] " : p.isOpenCodeFree() ? "[OpenCode] " : "[API] ";
            int kindColor = p.isTokenNest() ? AgentUi.ACCENT_GREEN : p.isOpenCodeFree() ? 0xFF9B8CFF : 0xFF7CCBFF;
            int tagW = font.width(kindTag);
            g.drawString(font, kindTag, left + 7, y + 5, kindColor, false);

            String activeSuffix = row.active() ? "  · " + tr("active_tag").getString() : "";
            Component nameLine = Component.literal(p.label).withStyle(ChatFormatting.BOLD)
                .append(Component.literal(activeSuffix).withStyle(Style -> Style.withBold(false).withColor(0x56D39A)));
            AgentUi.drawClipped(g, nameLine, left + 7 + tagW, y + 5, Math.max(20, textMaxW - tagW), AgentUi.TEXT_PRIMARY);

            String modelPart = (p.model == null || p.model.isBlank()) ? tr("no_model_yet").getString() : p.model;
            String authPart = p.isOpenCodeFree()
                ? tr("auth_tag_public").getString()
                : switch (row.authKind()) {
                    case OAUTH -> tr("auth_tag_oauth").getString();
                    case API_KEY -> tr("auth_tag_key").getString();
                    case NONE -> tr("auth_tag_none").getString();
                };
            String detail = shortHost(p) + " · " + modelPart + " · " + authPart;
            AgentUi.drawClipped(g, Component.literal(detail), left + 7, y + 17, textMaxW, AgentUi.TEXT_MUTED);
        }

        List<ClientSettings.ProviderProfile> all = allProviders();
        int perPage = rowsPerPage(all.size());
        int totalPages = Math.max(1, (all.size() + perPage - 1) / perPage);
        if (totalPages > 1) {
            int pagerY = listTop() + perPage * CARD_STEP + 4;
            String pageStr = (page + 1) + " / " + totalPages + " (" + all.size() + ")";
            g.drawCenteredString(font, Component.literal(pageStr), width / 2, pagerY, AgentUi.TEXT_MUTED);
        }

        int statusY = height - 44;
        int barColor = AgentUi.isReady() ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER;
        g.fill(left, statusY, left + 3, statusY + 14, barColor);
        AgentUi.drawClipped(g, status, left + 7, statusY + 3, formWidth - 7, AgentUi.TEXT_MUTED);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        List<ClientSettings.ProviderProfile> all = allProviders();
        int perPage = rowsPerPage(all.size());
        int totalPages = Math.max(1, (all.size() + perPage - 1) / perPage);
        if (totalPages > 1) {
            int nextPage = Math.max(0, Math.min(totalPages - 1, page + (vertical < 0 ? 1 : -1)));
            if (nextPage != page) {
                page = nextPage;
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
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

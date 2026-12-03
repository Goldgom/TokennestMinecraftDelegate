package top.goldgom.aibotassist.client;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

public final class AgentChatScreen extends Screen implements ImeManagedScreen {
    private sealed interface Row permits TextRow, TraceHeaderRow, TraceStepRow, TpCardRow, CommandCardRow, ItemsCardRow, RecipeCardRow, GuideRow, ExtensionRow {
        int y();
        int height();
    }

    private record TextRow(int y, int height, FormattedCharSequence text, int color, int stripeColor, boolean codeBg, int indent) implements Row {}
    private record TraceHeaderRow(int y, int height, AgentChatState.TurnTrace trace, boolean expanded) implements Row {}
    private record TraceStepRow(int y, int height, AgentChatState.ToolStep step, boolean last) implements Row {}
    private record TpCardRow(int y, int height, ChatCards.TpCard card, int stripeColor) implements Row {}
    private record CommandCardRow(int y, int height, ChatCards.CommandCard card, int stripeColor) implements Row {}
    private record ItemsCardRow(int y, int height, ChatCards.ItemsCard card, int stripeColor, int cols, boolean detailedRows) implements Row {}
    private record RecipeCardRow(int y, int height, ChatCards.RecipeCard card, int stripeColor, List<String> summaryLines) implements Row {}

    private record ExtensionRow(int y,int height,ChatCards.ExtensionCard card) implements Row {}
    private record GuideRow(int y,int height,GuideSpec spec) implements Row {}
    private GuidePanel guide;
    private GuideSpec openingGuide;

    public AgentChatScreen(GuideSpec guide) { this(); openingGuide=guide; }

    void openGuide(GuideSpec spec) {
        saveDraft();
        if (guide!=null) guide.removed();
        guide=new GuidePanel(spec,()->{guide.removed();guide=null;setFocused(input);});
        guide.init(minecraft,width,height);
    }

    private record ClickRegion(int x,int y,int w,int h,java.util.function.BiConsumer<Double,Double> action) {
        ClickRegion(int x,int y,int w,int h,Runnable action){this(x,y,w,h,(mx,my)->action.run());}
        boolean contains(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private record HoverSlot(int x, int y, int size, ItemStack stack, String rawId, int count) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + size && my >= y && my < y + size;
        }
    }

    private record MessageSpan(int yStart, int yEnd, String copyText) {}
    private record ContextMenuState(int x, int y, String text, String linkUrl) {}

    private ComposerBox input;
    private EditBox renameBox;
    private static int composerHeight = ComposerLayout.COMPACT_HEIGHT;
    private static final int COMPOSER_DEFAULT_EXPANDED = 68;
    private boolean draggingComposer;
    private long lastHandleClick;
    private int composerBottom, baseLogBottom;
    private AbstractButton send, stop, retry, serverStatusBtn, sidebarToggleBtn, newSessionBtn, renameSaveBtn;
    private AbstractWidget onboardTokenNestBtn, onboardCustomApiBtn, onboardOpenCodeBtn;
    private AbstractButton onboardManageBtn, bannerTokenNestBtn, bannerCustomApiBtn, bannerOpenCodeBtn, pickModelBtn;
    private final InputMethodOverlay ime = new InputMethodOverlay();
    private final List<AbstractWidget> quickChips = new ArrayList<>();
    private final Set<String> expandedTraces = new HashSet<>();
    private final List<ClickRegion> activeRegions = new ArrayList<>();
    private final List<ClickRegion> sidebarRegions = new ArrayList<>();
    private final List<HoverSlot> activeHoverSlots = new ArrayList<>();
    private List<MessageSpan> messageSpans = List.of();
    private ContextMenuState contextMenu = null;
    private int lastRenderedBaseY = 0;
    private int lastRenderedContentLeft = 0;
    private int lastRenderedViewTop = 0;
    private int lastRenderedViewBottom = 0;

    private static boolean sidebarPreferredOpen = true;
    private boolean sidebarVisible;
    private int sideLeft, sideRight, sidebarScroll;
    private String renamingSessionId = null;
    private String renamingDraft = "";
    private String confirmDeleteId = "";
    private long confirmDeleteUntil = 0L;
    private int lastSurvivalTier = 1;

    private int left, right, logTop, logBottom;
    private int onboardHeroLogoX, onboardHeroLogoY, onboardHeroScale;
    private int onboardTitleY, onboardSubY;
    private int openCodeNoteY = -1;
    private int readyHeroLogoX, readyHeroLogoY, readyHeroScale, readyTitleY, readySubY;
    private int headerBadgeX, headerBadgeY, headerBadgeW, headerToolbarLeft;
    private int bannerTextRight;
    private boolean lastConfiguredState;
    private boolean lastModelBlankState;
    private int scrollPx;
    private int totalContentHeight;
    private boolean waitingForSession;
    private String draftScope="";
    private boolean draggingScroll;
    private long cachedRevision = -1;
    private int cachedWidth;
    private int cachedExpandedHash;
    private List<Row> rows = List.of();
    private String toastText = "";
    private long toastUntil;

    public AgentChatScreen() {
        super(AgentUi.tr("chat.title"));
    }

    @Override
    protected void init() {
        cachedRevision = -1;
        saveDraft();
        if (renameBox != null) renamingDraft = renameBox.getValue();
        ime.clearRegistrations();
        if (guide!=null) guide.resize(minecraft,width,height);
        if (openingGuide!=null){openGuide(openingGuide);openingGuide=null;}
        quickChips.clear();
        onboardTokenNestBtn = null;
        onboardCustomApiBtn = null;
        onboardOpenCodeBtn = null;
        onboardManageBtn = null;
        openCodeNoteY = -1;
        bannerTokenNestBtn = null;
        bannerCustomApiBtn = null;
        bannerOpenCodeBtn = null;
        pickModelBtn = null;
        serverStatusBtn = null;
        newSessionBtn = null;
        renameBox = null;
        renameSaveBtn = null;
        contextMenu = null;
        headerBadgeW = 0;

        draftScope = ClientSessions.chatScope();
        waitingForSession = !ClientSessions.ready();
        lastConfiguredState = AgentUi.isConnectionConfigured();
        lastModelBlankState = !ClientServerApi.shared() && (ClientMod.settings.model == null || ClientMod.settings.model.isBlank());
        lastSurvivalTier = ClientMod.survivalTier;

        boolean canShowSidebar = width >= 320;
        sidebarVisible = sidebarPreferredOpen && canShowSidebar;
        if (sidebarVisible) {
            int totalWidth = Math.min(868, width - 12);
            sideLeft = (width - totalWidth) / 2;
            int sideW = Math.clamp(totalWidth / 4, 104, 160);
            sideRight = sideLeft + sideW;
            left = sideRight + 4;
            right = sideLeft + totalWidth;
        } else {
            int pw = Math.min(760, width - 16);
            left = (width - pw) / 2;
            right = left + pw;
            sideLeft = left;
            sideRight = left;
        }
        int panelWidth = right - left;
        int chatCenterX = (left + right) / 2;
        logTop = 36;
        logBottom = height - 56;
        if (sharedLoginWarning()) logBottom -= Math.max(0,font.wordWrapHeight(AgentUi.tr("chat.memory_privacy"),panelWidth-24)-9);
        baseLogBottom = logBottom;
        composerBottom = height - 21;
        composerHeight = ComposerLayout.snapHeight(composerHeight, maxComposerHeight());
        logBottom = baseLogBottom - (composerHeight - ComposerLayout.COMPACT_HEIGHT);

        int btnY = 11;
        // Sidebar widgets when open
        if (sidebarVisible) {
            newSessionBtn = addRenderableWidget(new AgentUi.CyberButton(
                sideRight - 46, btnY, 40, 18,
                AgentUi.tr("chat.session_new"), 0xFF4BE898, () -> {
                    saveDraft();
                    if (!ClientSessions.createSession(AgentUi.tr("chat.session_default_title").getString())) {
                        showToast(AgentUi.tr(ClientMod.isBusy() ? "chat.session_busy_new" : "chat.session_limit_reached").getString());
                        return;
                    }
                    renamingSessionId = null;
                    confirmDeleteId = "";
                    expandedTraces.clear();
                    scrollPx = 0;
                    draftScope = ClientSessions.chatScope();
                    if (input != null) input.setValue("");
                    rebuildWidgets();
                }
            ));

            if (renamingSessionId != null) {
                int boxW = Math.max(48, (sideRight - sideLeft) - 34);
                renameBox = new EditBox(font, sideLeft + 6, logTop + 3, boxW, 16, AgentUi.tr("chat.session_title_box"));
                renameBox.setMaxLength(24);
                renameBox.setValue(renamingDraft);
                renameBox.setResponder(v -> renamingDraft = v);
                ime.register(renameBox, true);
                addRenderableWidget(renameBox);
                setFocused(renameBox);
                renameSaveBtn = addRenderableWidget(new AgentUi.CyberButton(
                    sideRight - 24, logTop + 3, 18, 16,
                    Component.literal("✓"), 0xFF4BE898, this::commitInlineRename));
            }
        }

        // Top-left sidebar toggle button
        if (canShowSidebar) {
            sidebarToggleBtn = addRenderableWidget(new AgentUi.CyberButton(
                left + 8, btnY, 18, 18,
                Component.literal(sidebarVisible ? "◀" : "☰"),
                0xFF56DCF5,
                () -> {
                    sidebarPreferredOpen = !sidebarVisible;
                    renamingSessionId = null;
                    saveDraft();
                    rebuildWidgets();
                }
            ));
            sidebarToggleBtn.setTooltip(Tooltip.create(AgentUi.tr("chat.sessions_toggle_tip")));
        } else {
            sidebarToggleBtn = null;
        }

        // Top-right cyber toolbar: [服务器状态] (Mode 3/4), [手册], [mod设置], and [×]
        int cursorRight = right - 8;
        cursorRight -= 18;
        addRenderableWidget(new AgentUi.CyberButton(
            cursorRight, btnY, 18, 18, Component.literal("×"), 0xFFF26D6D, this::onClose));

        cursorRight -= 56;
        addRenderableWidget(new AgentUi.CyberButton(
            cursorRight, btnY, 54, 18, AgentUi.tr("chat.mod_settings"), 0xFF56CFF5, () -> {
                saveDraft();
                minecraft.setScreen(new SettingsScreen(this));
            }));

        if (HandbookClient.available()) {
            cursorRight -= 40;
            var bookBtn = new AgentUi.CyberButton(
                cursorRight, btnY, 38, 18, AgentUi.tr("chat.handbook_btn"), 0xFF56E0C8, () -> {
                    saveDraft();
                    HandbookClient.open();
                });
            bookBtn.setTooltip(Tooltip.create(AgentUi.tr("chat.handbook_tip")));
            addRenderableWidget(bookBtn);
        }

        // Server Status button: strictly hidden in Mode 1 & Mode 2!
        if (ClientMod.showServerStatusUi()) {
            cursorRight -= 60;
            serverStatusBtn = addRenderableWidget(new AgentUi.CyberButton(
                cursorRight, btnY, 58, 18, AgentUi.tr("chat.server_status_btn"), 0xFFF2C97D, () -> {
                    saveDraft();
                    ClientMod.openServerStatus(this, this::showToast);
                }));
        }
        headerToolbarLeft = cursorRight;

        int vh = Math.max(80, logBottom - logTop);
        int savedProviderCount = ClientMod.settings.providers == null ? 1 : ClientMod.settings.providers.size();

        // 1) Unconfigured Onboarding Hero Widgets (shown when !configured && empty)
        OnboardLayout onboard = OnboardLayout.plan(vh, savedProviderCount);
        onboardHeroScale = onboard.logoScale();
        int logoBox = onboard.logoBox();
        int cardH = onboard.cardH();
        boolean wantManageBtn = onboard.manageRow();

        onboardHeroLogoX = chatCenterX - logoBox / 2;
        onboardHeroLogoY = logTop + onboard.blockTop();
        onboardTitleY = onboardHeroLogoY + logoBox + 6;
        onboardSubY = onboardTitleY + 13;
        int cardsY = logTop + onboard.cardsY();

        int pairW = Math.min(440, panelWidth - 32);
        int cardW = (pairW - 10) / 2;
        int pairLeft = left + (panelWidth - pairW) / 2;

        onboardTokenNestBtn = addRenderableWidget(new AgentUi.OnboardingCardButton(
            pairLeft, cardsY, cardW, cardH,
            "TOKENNEST",
            AgentUi.tr("chat.onboard_tokennest"),
            AgentUi.tr("chat.onboard_tokennest_sub"),
            AgentUi.ACCENT_GREEN,
            () -> {
                saveDraft();
                minecraft.setScreen(new TokenNestConnectScreen(this));
            }
        ));
        onboardCustomApiBtn = addRenderableWidget(new AgentUi.OnboardingCardButton(
            pairLeft + cardW + 10, cardsY, pairW - cardW - 10, cardH,
            "CUSTOM API",
            AgentUi.tr("chat.onboard_custom"),
            AgentUi.tr("chat.onboard_custom_sub"),
            AgentUi.ACCENT_BLUE,
            () -> {
                saveDraft();
                minecraft.setScreen(new CustomApiConnectScreen(this, null));
            }
        ));

        // Zero-setup option: anonymous OpenCode Zen free models. The full-width
        // card names the source and the shared-quota instability; on short
        // viewports a compact button plus a note line keep the same disclosure.
        int openCodeH = OnboardLayout.OPEN_CODE_CARD_H;
        int openCodeY = logTop + onboard.openCodeY();
        boolean openCodePlaced = false;
        if (onboard.openCodeCard() && openCodeY + openCodeH <= logBottom - 3) {
            AgentUi.OnboardingCardButton openCodeCard = new AgentUi.OnboardingCardButton(
                pairLeft, openCodeY, pairW, openCodeH,
                "OPENCODE.AI",
                AgentUi.tr("chat.onboard_opencode"),
                AgentUi.tr("chat.onboard_opencode_sub"),
                0xFF9B8CFF,
                () -> {
                    saveDraft();
                    if (ClientMod.useOpenCodeFree()) showToast(AgentUi.tr("chat.onboard_opencode_enabled").getString());
                    else showToast(AgentUi.tr("chat.need_connect_toast").getString());
                    rebuildWidgets();
                }
            );
            openCodeCard.setTooltip(Tooltip.create(AgentUi.tr("chat.onboard_opencode_tip")));
            onboardOpenCodeBtn = addRenderableWidget(openCodeCard);
            openCodePlaced = true;
        }

        int secondaryY = logTop + onboard.secondaryY();
        int secondaryW = openCodePlaced ? Math.min(210, pairW) : Math.min(320, pairW);
        int secondaryLeft = left + (panelWidth - secondaryW) / 2;
        if ((wantManageBtn || !openCodePlaced) && secondaryY + 18 <= logBottom - 3) {
            if (openCodePlaced) {
                onboardManageBtn = addRenderableWidget(new AgentUi.CyberButton(
                    secondaryLeft, secondaryY, secondaryW, 18,
                    Component.translatable("aibotassist.connect.manage_providers_count", savedProviderCount),
                    0xFF56CFF5,
                    () -> {
                        saveDraft();
                        minecraft.setScreen(new ConnectionConfigScreen(this));
                    }
                ));
            } else {
                int gap = 6;
                int actionW = (secondaryW - gap) / 2;
                onboardManageBtn = addRenderableWidget(new AgentUi.CyberButton(
                    secondaryLeft, secondaryY, actionW, 18,
                    Component.translatable("aibotassist.connect.manage_providers_count", savedProviderCount),
                    0xFF56CFF5,
                    () -> {
                        saveDraft();
                        minecraft.setScreen(new ConnectionConfigScreen(this));
                    }
                ));
                onboardOpenCodeBtn = addRenderableWidget(new AgentUi.CyberButton(
                    secondaryLeft + actionW + gap, secondaryY, secondaryW - actionW - gap, 18,
                    AgentUi.tr("chat.banner_opencode"),
                    0xFF9B8CFF,
                    () -> {
                        saveDraft();
                        if (ClientMod.useOpenCodeFree()) showToast(AgentUi.tr("chat.onboard_opencode_enabled").getString());
                        else showToast(AgentUi.tr("chat.need_connect_toast").getString());
                        rebuildWidgets();
                    }
                ));
                onboardOpenCodeBtn.setTooltip(Tooltip.create(AgentUi.tr("chat.onboard_opencode_tip")));
                if (onboard.noteY() > 0) openCodeNoteY = logTop + onboard.noteY();
            }
        }

        // Compact reconnect banner buttons when !configured && !empty (chat history exists).
        // The free-tier option is always offered here too; Custom API only joins
        // when the banner is wide enough for three readable buttons.
        String openCodeBannerLabel = AgentUi.tr("chat.banner_opencode").getString();
        if (panelWidth >= 560) {
            bannerTokenNestBtn = addRenderableWidget(new AgentUi.CyberButton(
                right - 292, logTop + 4, 88, 17, AgentUi.tr("chat.onboard_tokennest"), AgentUi.ACCENT_GREEN, () -> {
                    saveDraft();
                    minecraft.setScreen(new TokenNestConnectScreen(this));
                }));
            bannerCustomApiBtn = addRenderableWidget(new AgentUi.CyberButton(
                right - 200, logTop + 4, 92, 17, AgentUi.tr("chat.onboard_custom"), AgentUi.ACCENT_BLUE, () -> {
                    saveDraft();
                    minecraft.setScreen(new CustomApiConnectScreen(this, null));
                }));
            bannerOpenCodeBtn = openCodeBannerButton(right - 104, 92);
            bannerTextRight = right - 298;
        } else if (panelWidth >= 420) {
            bannerTokenNestBtn = addRenderableWidget(new AgentUi.CyberButton(
                right - 258, logTop + 4, 88, 17, AgentUi.tr("chat.onboard_tokennest"), AgentUi.ACCENT_GREEN, () -> {
                    saveDraft();
                    minecraft.setScreen(new TokenNestConnectScreen(this));
                }));
            bannerCustomApiBtn = addRenderableWidget(new AgentUi.CyberButton(
                right - 166, logTop + 4, 78, 17, AgentUi.tr("chat.onboard_custom"), AgentUi.ACCENT_BLUE, () -> {
                    saveDraft();
                    minecraft.setScreen(new CustomApiConnectScreen(this, null));
                }));
            bannerOpenCodeBtn = openCodeBannerButton(right - 84, 76);
            bannerTextRight = right - 264;
            if (font.width(openCodeBannerLabel) > 68) bannerOpenCodeBtn.setMessage(AgentUi.tr("chat.banner_opencode_short"));
        } else {
            bannerTokenNestBtn = addRenderableWidget(new AgentUi.CyberButton(
                right - 186, logTop + 4, 88, 17, AgentUi.tr("chat.onboard_tokennest"), AgentUi.ACCENT_GREEN, () -> {
                    saveDraft();
                    minecraft.setScreen(new TokenNestConnectScreen(this));
                }));
            bannerOpenCodeBtn = openCodeBannerButton(right - 94, 86);
            bannerTextRight = right - 192;
        }

        // 2) Configured Empty-State Hero + 2x2 Quick Prompt Cards
        readyHeroScale = vh >= 166 ? 2 : 1;
        int readyLogoSize = 20 * readyHeroScale;
        String[] chipKeys = {"chip_observe", "chip_view", "chip_build", "chip_redstone"};
        String[] chipPrompts = {"chip_observe_prompt", "chip_view_prompt", "chip_build_prompt", "chip_redstone_prompt"};
        int[] chipAccents = {AgentUi.ACCENT_GREEN, AgentUi.ACCENT_BLUE, 0xFFE2A952, 0xFFF28B82};

        int chipCols = panelWidth >= 340 ? 2 : 1;
        int gridW = Math.min(540, panelWidth - 36);
        int gridLeft = left + (panelWidth - gridW) / 2;
        int chipWidth = (gridW - (chipCols - 1) * 8) / chipCols;
        int chipRows = (chipKeys.length + chipCols - 1) / chipCols;
        int chipsTotalH = chipRows * 21 + (chipRows - 1) * 5;
        boolean needModelBtn = lastConfiguredState && lastModelBlankState;
        int readyHeaderH = readyLogoSize + 6 + 10 + 12 + (needModelBtn ? 22 : 0) + 8;
        int readyTop = Math.max(logTop + 6, logTop + (vh - (readyHeaderH + chipsTotalH)) / 2);

        readyHeroLogoX = chatCenterX - readyLogoSize / 2;
        readyHeroLogoY = readyTop;
        readyTitleY = readyHeroLogoY + readyLogoSize + 5;
        readySubY = readyTitleY + 12;

        int chipStartY = readySubY + 14 + (needModelBtn ? 22 : 0);
        if (needModelBtn) {
            int pickW = 128;
            pickModelBtn = addRenderableWidget(new AgentUi.CyberButton(
                chatCenterX - pickW / 2, readySubY + 12, pickW, 18,
                Component.translatable("aibotassist.settings.models"), 0xFF56CFF5,
                () -> handleQuickPickModel(pickModelBtn)));
        }

        for (int i = 0; i < chipKeys.length; i++) {
            int col = i % chipCols;
            int row = i / chipCols;
            int cy = chipStartY + row * 26;
            if (cy + 21 > logBottom - 4) break;
            final String promptKey = chipPrompts[i];
            var chip = new AgentUi.QuickChipButton(
                gridLeft + col * (chipWidth + 8), cy, chipWidth, 21,
                AgentUi.tr("chat." + chipKeys[i]), chipAccents[i],
                () -> {
                    String text = AgentUi.tr("chat." + promptKey).getString();
                    input.setValue(text);
                    input.moveCursorToEnd(false);
                    ClientMod.chat.draft(text);
                    setFocused(input);
                }
            );
            quickChips.add(addRenderableWidget(chip));
        }

        // 3) Bottom Message Composer
        int composerY = composerBottom - ComposerLayout.COMPACT_HEIGHT;
        int pillW = 26;
        ime.setModePillBounds(left + 10, composerY, pillW, 20);
        input = new ComposerBox(font, left + 10 + pillW + 3, composerBottom - composerHeight,
            Math.max(40, panelWidth - 138 - pillW - 3), composerHeight, AgentUi.tr("chat.input"));
        input.setMaxLength(2000);
        input.setValue(ClientMod.chat.draft());
        input.setHint(AgentUi.tr(lastConfiguredState ? "chat.input" : "chat.input_unconfigured"));
        input.setResponder(ClientMod.chat::draft);
        ime.register(input, false);
        addRenderableWidget(input);
        if (lastConfiguredState) {
            setInitialFocus(input);
        }

        retry = addRenderableWidget(new AgentUi.CyberButton(
            right - 178, composerY, 52, 20, AgentUi.tr("chat.retry"), 0xFFF2C97D, ClientMod::retryLastAgent));
        send = addRenderableWidget(new AgentUi.CyberButton(
            right - 122, composerY, 52, 20, AgentUi.tr("chat.send"), 0xFF4BE898, this::submit));
        stop = addRenderableWidget(new AgentUi.CyberButton(
            right - 66, composerY, 56, 20, AgentUi.tr("chat.stop"), 0xFFF26D6D, ClientMod::cancelAgent));

        syncDynamicWidgetVisibility();
    }

    private void handleQuickPickModel(AbstractButton btn) {
        openModelSwitcher();
    }

    private void openModelSwitcher() {
        saveDraft();
        minecraft.setScreen(new ModelSwitcherScreen(this));
    }

    // ---- resizable composer ----

    private int maxComposerHeight() {
        int room = baseLogBottom - logTop - 90;
        return Math.max(ComposerLayout.COMPACT_HEIGHT, Math.min(180, ComposerLayout.COMPACT_HEIGHT + room));
    }

    private void applyComposerLayout() {
        composerHeight = ComposerLayout.snapHeight(composerHeight, maxComposerHeight());
        logBottom = baseLogBottom - (composerHeight - ComposerLayout.COMPACT_HEIGHT);
        if (input != null) {
            input.setY(composerBottom - composerHeight);
            input.setHeight(composerHeight);
        }
        scrollPx = clampScrollPx(scrollPx);
    }

    private boolean overComposerHandle(double mx, double my) {
        if (input == null || guide != null || maxComposerHeight() <= ComposerLayout.COMPACT_HEIGHT + 4) return false;
        int top = input.getY();
        return mx >= input.getX() && mx <= input.getX() + input.getWidth() && my >= top - 6 && my < top;
    }

    private void renderComposerHandle(GuiGraphics g, int mx, int my) {
        if (input == null || maxComposerHeight() <= ComposerLayout.COMPACT_HEIGHT + 4) return;
        boolean hot = draggingComposer || overComposerHandle(mx, my);
        int cx = input.getX() + input.getWidth() / 2;
        int y = input.getY() - 4;
        int half = hot ? 18 : 12;
        int color = hot ? 0xFF9AD8FF : 0x885C7A99;
        g.fill(cx - half, y, cx + half, y + 1, color);
        g.fill(cx - half + 4, y + 2, cx + half - 4, y + 3, color);
        if (hot && !draggingComposer && !ime.overlapsOverlay(mx, my)) {
            g.renderTooltip(font, AgentUi.tr("chat.composer_resize_tip"), mx, my);
        }
    }

    /** The free-tier banner action; its tooltip carries the source and stability note. */
    private AbstractButton openCodeBannerButton(int x, int width) {
        var button = addRenderableWidget(new AgentUi.CyberButton(
            x, logTop + 4, width, 17, AgentUi.tr("chat.banner_opencode"), 0xFF9B8CFF, () -> {
                saveDraft();
                if (ClientMod.useOpenCodeFree()) showToast(AgentUi.tr("chat.onboard_opencode_enabled").getString());
                else showToast(AgentUi.tr("chat.need_connect_toast").getString());
                rebuildWidgets();
            }));
        button.setTooltip(Tooltip.create(AgentUi.tr("chat.onboard_opencode_tip")));
        return button;
    }

    private void syncDynamicWidgetVisibility() {
        boolean empty = rows.isEmpty();
        boolean configured = AgentUi.isConnectionConfigured();
        boolean canRetry = ClientMod.canRetry();

        boolean showOnboardHero = empty && !configured;
        boolean showReadyHero = empty && configured;
        boolean showReconnectBanner = !empty && !configured;

        if (onboardTokenNestBtn != null) onboardTokenNestBtn.visible = showOnboardHero;
        if (onboardCustomApiBtn != null) onboardCustomApiBtn.visible = showOnboardHero;
        if (onboardOpenCodeBtn != null) onboardOpenCodeBtn.visible = showOnboardHero;
        if (onboardManageBtn != null) onboardManageBtn.visible = showOnboardHero;

        if (bannerTokenNestBtn != null) bannerTokenNestBtn.visible = showReconnectBanner;
        if (bannerCustomApiBtn != null) bannerCustomApiBtn.visible = showReconnectBanner;
        if (bannerOpenCodeBtn != null) bannerOpenCodeBtn.visible = showReconnectBanner;

        if (pickModelBtn != null) {
            pickModelBtn.visible = showReadyHero && !ClientServerApi.shared() && ClientMod.settings.model.isBlank();
        }
        for (AbstractWidget chip : quickChips) {
            chip.visible = showReadyHero;
            chip.active = ClientSessions.ready() && !ClientMod.isBusy();
        }

        if (retry != null) {
            retry.visible = canRetry;
            retry.active = canRetry;
        }
        if (input != null) {
            int rightControlsW = canRetry ? 194 : 138;
            int desiredW = Math.max(40, (right - left) - rightControlsW - 26 - 3);
            if (input.getWidth() != desiredW) input.setWidth(desiredW);
            input.setEditable(ClientSessions.ready());
            input.setHint(AgentUi.tr(configured ? "chat.input" : "chat.input_unconfigured"));
        }
        if (send != null) {
            String command=input.getValue().stripLeading().split("\\s+",2)[0];
            boolean local=Set.of("/guide","/recipe","/tree","/map").contains(command);
            send.active = (configured || local) && ClientSessions.ready() && !ClientMod.isBusy()
                && (!input.getValue().isBlank() || ime.isComposing());
        }
        if (stop != null) {
            stop.active = ClientMod.isBusy();
        }
    }

    private Component hudLabel() {
        return AgentUi.tr(ClientMod.settings.hudEnabled ? "hud.on" : "hud.off");
    }

    void saveDraft() {
        if (input != null && !waitingForSession && draftScope.equals(ClientSessions.chatScope())) ClientMod.chat.draft(input.getValue());
    }

    private void showToast(String message) {
        toastText = message;
        toastUntil = System.currentTimeMillis() + 2600L;
    }

    private void submit() {
        ime.flushActiveCompositionToBox();
        String[] local=input.getValue().trim().split("\\s+");
        if (local[0].equals("/map")) {
            try {top.goldgom.aibotassist.client.compat.NativeMap.showLocal(local.length>1?local[1]:"");input.setValue("");}
            catch(Exception | LinkageError e) {showToast(AgentUi.tr("ext.map_unavailable").getString());}
            return;
        }
        if (local[0].equals("/guide") || local[0].equals("/recipe") || local[0].equals("/tree")) {
            try {
                String kind=local[0].equals("/guide")?"ponder":local[0].equals("/tree")?"craft_tree":"recipe_view";
                var args=new com.google.gson.JsonObject();
                if(local.length>1)args.addProperty("item",local[1]);
                if(local.length>2)args.addProperty("count",Integer.parseInt(local[2]));
                var spec=GuideSpec.parse(args,kind);
                if(spec==null || local.length>3)throw new IllegalArgumentException();
                input.setValue("");openGuide(spec);
            } catch(RuntimeException ex){showToast(Component.translatable("aibotassist.guide.usage").getString());}
            return;
        }
        if (!AgentUi.isConnectionConfigured()) {
            showToast(AgentUi.tr("chat.need_connect_toast").getString());
            return;
        }
        if (ClientMod.sendMessage(input.getValue())) {
            input.setValue("");
            ClientMod.chat.draft("");
            scrollPx = 0;
        }
        setFocused(input);
    }

    private void copyLatestReply() {
        var msgs = ClientMod.chat.messages();
        String target = null;
        for (int i = msgs.size() - 1; i >= 0; i--) {
            if (msgs.get(i).role() == AgentChatState.Role.ASSISTANT) {
                target = msgs.get(i).text();
                break;
            }
        }
        if (target == null) {
            for (int i = msgs.size() - 1; i >= 0; i--) {
                if (msgs.get(i).role() != AgentChatState.Role.TRACE) {
                    target = msgs.get(i).text();
                    break;
                }
            }
        }
        if (target != null && !target.isBlank()) {
            minecraft.keyboardHandler.setClipboard(target);
            showToast(AgentUi.tr("chat.copied").getString());
        }
    }

    private String lastUserMessage() {
        var msgs = ClientMod.chat.messages();
        for (int i = msgs.size() - 1; i >= 0; i--) {
            if (msgs.get(i).role() == AgentChatState.Role.USER) return msgs.get(i).text();
        }
        return "";
    }

    private int viewportHeight() {
        return Math.max(20, logBottom - logTop - 10);
    }

    /** Space for one complete inline card, including the margins after a chat message. */
    public int availableCardHeight() {
        return viewportHeight() - (AgentUi.isConnectionConfigured() ? 0 : 23) - 10;
    }

    private int maxScrollPx() {
        return Math.max(0, totalContentHeight - viewportHeight());
    }

    private int clampScrollPx(int val) {
        return Math.max(0, Math.min(val, maxScrollPx()));
    }

    private void rebuildLayoutIfNeeded() {
        int wrapWidth = Math.max(60, right - left - 44);
        long revision = ClientMod.chat.revision();
        int expHash = expandedTraces.hashCode();
        if (cachedRevision == revision && cachedWidth == wrapWidth && cachedExpandedHash == expHash) return;

        int prevTotal = totalContentHeight;
        List<Row> built = new ArrayList<>();
        List<MessageSpan> spans = new ArrayList<>();
        int cursorY = 0;

        for (var message : ClientMod.chat.messages()) {
            int msgStartY = cursorY;
            if (message.role() == AgentChatState.Role.TRACE) {
                AgentChatState.TurnTrace trace = AgentChatState.decodeTrace(message.text());
                if (trace == null) continue;
                boolean expanded = expandedTraces.contains(trace.id());
                built.add(new TraceHeaderRow(cursorY, 17, trace, expanded));
                cursorY += 18;
                StringBuilder traceText = new StringBuilder();
                List<AgentChatState.ToolStep> steps = trace.steps();
                for (int i = 0; i < steps.size(); i++) {
                    var st = steps.get(i);
                    if (!traceText.isEmpty()) traceText.append('\n');
                    traceText.append(AgentUi.tr("trace.round", st.turn()).getString()).append(" · ").append(st.tool())
                        .append(st.argHint().isEmpty() ? "" : " (" + st.argHint() + ")").append(" · ").append(st.status());
                    if (expanded) {
                        built.add(new TraceStepRow(cursorY, 12, st, i == steps.size() - 1));
                        cursorY += 12;
                    }
                }
                cursorY += 4;
                if (!traceText.isEmpty()) spans.add(new MessageSpan(msgStartY, cursorY, traceText.toString()));
                continue;
            }

            String speaker = switch (message.role()) {
                case USER -> AgentUi.tr("chat.you").getString();
                case ASSISTANT -> ClientMod.settings.name;
                case NOTICE -> AgentUi.tr("chat.notice").getString();
                case TRACE -> "";
            };
            int stripe = switch (message.role()) {
                case USER -> AgentUi.ACCENT_BLUE;
                case ASSISTANT -> AgentUi.ACCENT_GREEN;
                case NOTICE -> AgentUi.ACCENT_AMBER;
                case TRACE -> 0;
            };
            int headerColor = switch (message.role()) {
                case USER -> 0xFF8ED0FF;
                case ASSISTANT -> 0xFF7CE8B5;
                case NOTICE -> 0xFFE5B976;
                case TRACE -> 0;
            };
            int bodyColor = switch (message.role()) {
                case USER -> 0xFFE2F1FF;
                case ASSISTANT -> 0xFFF2F6FC;
                case NOTICE -> 0xFFB8C6D8;
                case TRACE -> 0;
            };

            Component header = Component.literal(speaker).withStyle(ChatFormatting.BOLD);
            built.add(new TextRow(cursorY, 12, header.getVisualOrderText(), headerColor, stripe, false, 0));
            cursorY += 12;

            List<ChatCards.Segment> segments = message.role() == AgentChatState.Role.ASSISTANT
                ? ChatCards.parse(message.text())
                : List.of(new ChatCards.TextSegment(message.text()));

            for (ChatCards.Segment seg : segments) {
                if (seg instanceof ChatCards.TextSegment textSeg) {
                    cursorY = appendMarkdownRows(built, cursorY, textSeg.text(), wrapWidth, bodyColor, stripe);
                } else if (seg instanceof ChatCards.TpCard tp) {
                    cursorY += 2;
                    built.add(new TpCardRow(cursorY, 28, tp, stripe));
                    cursorY += 31;
                } else if (seg instanceof ChatCards.CommandCard cmd) {
                    cursorY += 2;
                    built.add(new CommandCardRow(cursorY, 28, cmd, stripe));
                    cursorY += 31;
                } else if (seg instanceof ChatCards.ItemsCard itemsCard) {
                    cursorY += 2;
                    boolean detailed = itemsCard.items().size() <= 4;
                    int cols = detailed
                        ? Math.max(1, Math.min(2, (wrapWidth - 16) / 160))
                        : Math.max(4, (wrapWidth - 20) / 22);
                    int itemRows = (itemsCard.items().size() + cols - 1) / cols;
                    int cardH = 20 + itemRows * 21 + (itemsCard.note().isEmpty() ? 4 : 13);
                    built.add(new ItemsCardRow(cursorY, cardH, itemsCard, stripe, cols, detailed));
                    cursorY += cardH + 3;
                } else if (seg instanceof ChatCards.ExtensionCard card) {
                    var renderer=top.goldgom.aibotassist.api.client.AgentClientExtensions.card(card.type());
                    int h=renderer==null?16:renderer.height();
                    built.add(new ExtensionRow(cursorY,h,card));cursorY+=h+4;
                } else if (seg instanceof GuideSpec spec) {
                    built.add(new GuideRow(cursorY,24,spec));cursorY+=27;
                } else if (seg instanceof ChatCards.RecipeCard recipe) {
                    cursorY += 2;
                    List<String> summary = summarizeRecipeIngredients(recipe);
                    int cardH = recipe.smeltingLayout() ? 64 : 78;
                    built.add(new RecipeCardRow(cursorY, cardH, recipe, stripe, summary));
                    cursorY += cardH + 3;
                }
            }
            cursorY += 6;
            spans.add(new MessageSpan(msgStartY, cursorY, message.text()));
        }

        // Keep bounded row count for safety
        if (built.size() > 3000) {
            built = built.subList(built.size() - 3000, built.size());
        }
        rows = List.copyOf(built);
        messageSpans = List.copyOf(spans);
        totalContentHeight = cursorY;
        if (scrollPx > 0 && cachedRevision == revision && cachedExpandedHash != expHash) {
            // Preserve viewport anchor on manual expand/collapse
            scrollPx = clampScrollPx(scrollPx + (totalContentHeight - prevTotal));
        } else if (scrollPx > 0) {
            scrollPx = clampScrollPx(scrollPx + (totalContentHeight - prevTotal));
        } else {
            scrollPx = 0;
        }
        cachedRevision = revision;
        cachedWidth = wrapWidth;
        cachedExpandedHash = expHash;
    }

    private int appendMarkdownRows(List<Row> out, int cursorY, String text, int wrapWidth, int bodyColor, int stripe) {
        boolean inCode = false;
        String[] rawLines = text.split("\\r?\\n", -1);
        for (String raw : rawLines) {
            String trimmed = raw.trim();
            if (trimmed.startsWith("```")) {
                inCode = !inCode;
                continue;
            }
            if (inCode) {
                String codeRow = raw.isEmpty() ? " " : raw;
                for (var wrapped : font.split(ChatLinks.parseCodeLine(codeRow), Math.max(24, wrapWidth - 12))) {
                    out.add(new TextRow(cursorY, 11, wrapped, 0xFFA6E3FF, stripe, true, 6));
                    cursorY += 11;
                }
                continue;
            }
            if (trimmed.isEmpty()) {
                out.add(new TextRow(cursorY, 6, FormattedCharSequence.EMPTY, bodyColor, stripe, false, 0));
                cursorY += 6;
                continue;
            }
            int indent = 2;
            int rowColor = bodyColor;
            Component formatted;
            if (trimmed.startsWith("### ") || trimmed.startsWith("## ") || trimmed.startsWith("# ")) {
                int sp = trimmed.indexOf(' ');
                formatted = parseInlineMarkdown(trimmed.substring(sp + 1), Style.EMPTY.withBold(true));
                rowColor = 0xFFEAF4FF;
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                formatted = Component.literal("• ").append(parseInlineMarkdown(trimmed.substring(2), Style.EMPTY));
                indent = 6;
            } else {
                formatted = parseInlineMarkdown(raw, Style.EMPTY);
            }
            for (var wrapped : font.split(formatted, Math.max(24, wrapWidth - indent))) {
                out.add(new TextRow(cursorY, 11, wrapped, rowColor, stripe, false, indent));
                cursorY += 11;
            }
        }
        return cursorY;
    }

    private List<String> summarizeRecipeIngredients(ChatCards.RecipeCard recipe) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ChatCards.ItemEntry entry : recipe.grid()) {
            if (!entry.empty()) {
                counts.merge(entry.id(), Math.max(1, entry.count()), Integer::sum);
            }
        }
        List<String> out = new ArrayList<>();
        for (var e : counts.entrySet()) {
            ItemStack st = resolveStack(e.getKey());
            out.add(st.getHoverName().getString() + " ×" + e.getValue());
            if (out.size() >= 4) break;
        }
        return List.copyOf(out);
    }

    private static Component parseInlineMarkdown(String line, Style baseStyle) {
        return ChatLinks.parseInline(line, baseStyle);
    }

    private static ItemStack resolveStack(String itemId) {
        if (itemId == null || itemId.isBlank()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(ChatCards.normalizeItemId(itemId));
        if (rl != null) {
            Optional<Item> found = BuiltInRegistries.ITEM.getOptional(rl);
            if (found.isPresent() && found.get() != Items.AIR) {
                return new ItemStack(found.get(), 1);
            }
        }
        return new ItemStack(Items.BARRIER, 1);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.renderBackground(graphics, mouseX, mouseY, delta);
        if (sidebarVisible) {
            AgentUi.drawPanel(graphics, sideLeft, 6, sideRight, height - 6);
            graphics.fill(sideLeft + 5, logTop, sideRight - 5, height - 28, AgentUi.PANEL_INNER);
        }
        AgentUi.drawPanel(graphics, left, 6, right, height - 6);
        graphics.fill(left + 8, logTop, right - 8, logBottom, AgentUi.PANEL_INNER);
        graphics.fill(left + 8, logBottom, right - 8, logBottom + 1, 0x384E7396);
    }

    void loginModeChanged() {
        waitingForSession = true;
        ime.onScreenRemoved();
        if (guide!=null) { guide.removed();guide=null; }
        expandedTraces.clear();
        scrollPx=0;
        rebuildWidgets();
    }

    private boolean sharedLoginWarning() {
        return ClientServerApi.policy().showOwnerPrivacyNotice(minecraft.getSingleplayerServer()==null);
    }
    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        if (guide!=null) {
            renderBackground(graphics,-100,-100,delta);
            graphics.flush();
            guide.render(graphics,mouseX,mouseY,delta);
            return;
        }
        if (waitingForSession && ClientSessions.ready()) {
            draftScope = ClientSessions.chatScope();
            input.setValue(ClientMod.chat.draft());
            cachedRevision = -1;
            waitingForSession = false;
        }
        rebuildLayoutIfNeeded();
        activeRegions.clear();
        sidebarRegions.clear();
        activeHoverSlots.clear();

        boolean empty = rows.isEmpty();
        boolean configured = AgentUi.isConnectionConfigured();
        syncDynamicWidgetVisibility();

        // Draw subtle background banner when history exists but connection is missing
        if (!empty && !configured) {
            graphics.fill(left + 9, logTop + 2, right - 9, logTop + 23, 0xCC162436);
            graphics.fill(left + 9, logTop + 22, right - 9, logTop + 23, 0x664EA8DE);
        }

        super.render(graphics, mouseX, mouseY, delta);

        if (sidebarVisible) {
            renderSessionSidebar(graphics, mouseX, mouseY);
        }
        renderComposerHandle(graphics, mouseX, mouseY);

        // Top compact header bar with 16x16 Brand Robot Logo & zero-overlap clickable provider pill
        int dotColor = AgentUi.color();
        int logoOffset = sidebarToggleBtn != null ? 30 : 10;
        AgentUi.drawBrandLogo(graphics, left + logoOffset, 12, 1, AgentUi.currentBrandState());

        int headerRightLimit = headerToolbarLeft - 8;

        String rawName = ClientMod.settings.name == null ? "AI" : ClientMod.settings.name;
        String titleStr = "AI".equalsIgnoreCase(rawName) ? title.getString() : rawName;
        int titleX = left + logoOffset + 20;
        int maxTitleW = Math.max(28, Math.min(font.width(titleStr), headerRightLimit - titleX - 72));
        AgentUi.drawClipped(graphics, Component.literal(titleStr).withStyle(ChatFormatting.BOLD),
            titleX, 15, maxTitleW + 4, AgentUi.TEXT_PRIMARY);

        headerBadgeX = titleX + 5 + maxTitleW;
        headerBadgeY = 13;
        headerBadgeW = 0;
        int availBadgeW = headerRightLimit - headerBadgeX;
        if (availBadgeW >= 42) {
            String pillLabel = AgentUi.connectionBadgeText() + " ▾";
            int estW = Math.min(availBadgeW, font.width(pillLabel) + 10);
            boolean pillHover = mouseX >= headerBadgeX && mouseX <= headerBadgeX + estW
                && mouseY >= headerBadgeY && mouseY <= headerBadgeY + 13;
            int connFg = AgentUi.isReady() ? AgentUi.ACCENT_GREEN
                : (configured ? 0xFF9AD8FF : AgentUi.ACCENT_AMBER);
            headerBadgeW = AgentUi.drawBadgeClipped(
                graphics, pillLabel, headerBadgeX, headerBadgeY, availBadgeW, 0x661A2B3E, connFg, pillHover
            );

            int skillX = headerBadgeX + headerBadgeW + 5;
            int skillCount = ClientMod.activeSkillCount();
            if (skillCount > 0 && headerRightLimit - skillX >= 50) {
                AgentUi.drawBadgeClipped(
                    graphics, AgentUi.tr("badge.skills", skillCount).getString(),
                    skillX, 13, headerRightLimit - skillX, 0x5518332C, 0xFF7BE3B3, false
                );
            }
        }
        AgentUi.drawActivityBar(graphics, left + 8, logTop, right - 8, ClientMod.isBusy(), dotColor);

        // Scrollable chat & card viewport
        int bannerOffset = (!empty && !configured) ? 23 : 0;
        int viewTop = logTop + 3 + bannerOffset;
        int viewBottom = logBottom - 3;
        int contentLeft = left + 18;
        int contentRight = right - 18;
        int cardWidth = Math.max(80, contentRight - contentLeft - 2);
        int effectiveViewportH = Math.max(20, viewBottom - viewTop - 4);
        int baseY = totalContentHeight <= effectiveViewportH
            ? (viewTop + 3)
            : (logBottom - 5 - totalContentHeight + scrollPx);
        lastRenderedBaseY = baseY;
        lastRenderedContentLeft = contentLeft;
        lastRenderedViewTop = viewTop;
        lastRenderedViewBottom = viewBottom;

        if (!empty && !configured) {
            AgentUi.drawBrandLogo(graphics, left + 14, logTop + 5, 1, AgentUi.BrandState.EMBLEM);
            AgentUi.drawClipped(graphics, AgentUi.tr("chat.unconfigured_banner"),
                left + 34, logTop + 9, Math.max(30, bannerTextRight - (left + 34)), AgentUi.ACCENT_AMBER);
        }

        int chatCenterX = (left + right) / 2;
        graphics.enableScissor(left + 9, viewTop, right - 9, viewBottom);
        if (empty && !configured) {
            // Unconfigured Welcome Onboarding Hero (Brand Robot Emblem + Title + Subtitle; buttons already rendered by super.render)
            AgentUi.drawBrandBadge(graphics, onboardHeroLogoX, onboardHeroLogoY, onboardHeroScale, AgentUi.BrandState.EMBLEM, 232);
            Component heroTitle = AgentUi.tr("chat.onboard_title").copy().withStyle(ChatFormatting.BOLD);
            int tw = font.width(heroTitle);
            graphics.drawString(font, heroTitle, chatCenterX - tw / 2, onboardTitleY, AgentUi.TEXT_PRIMARY, false);
            String subStr = font.plainSubstrByWidth(AgentUi.tr("chat.onboard_subtitle").getString(), Math.max(60, right - left - 36));
            graphics.drawString(font, subStr, chatCenterX - font.width(subStr) / 2, onboardSubY, AgentUi.TEXT_MUTED, false);
            if (openCodeNoteY > 0) {
                String note = font.plainSubstrByWidth(AgentUi.tr("chat.onboard_opencode_note").getString(), Math.max(60, right - left - 36));
                graphics.drawString(font, note, chatCenterX - font.width(note) / 2, openCodeNoteY, AgentUi.ACCENT_AMBER, false);
            }
        } else if (empty) {
            // Configured Ready Empty-State Hero
            AgentUi.drawBrandBadge(graphics, readyHeroLogoX, readyHeroLogoY, readyHeroScale, AgentUi.BrandState.READY, 224);
            Component readyTitle = AgentUi.tr("chat.ready_greeting", ClientMod.settings.name).copy().withStyle(ChatFormatting.BOLD);
            graphics.drawString(font, readyTitle, chatCenterX - font.width(readyTitle) / 2, readyTitleY, AgentUi.TEXT_PRIMARY, false);

            String readySub = (!ClientServerApi.shared() && ClientMod.settings.model.isBlank())
                ? AgentUi.tr("status.model_missing").getString()
                : AgentUi.tr("chat.ready_subtitle", AgentUi.connectionBadgeText()).getString();
            String clippedSub = font.plainSubstrByWidth(readySub, Math.max(60, right - left - 36));
            int subColor = (!ClientServerApi.shared() && ClientMod.settings.model.isBlank()) ? AgentUi.ACCENT_AMBER : AgentUi.TEXT_MUTED;
            graphics.drawString(font, clippedSub, chatCenterX - font.width(clippedSub) / 2, readySubY, subColor, false);
        } else {
            boolean mouseInViewport = mouseX >= left + 9 && mouseX <= right - 9 && mouseY >= viewTop && mouseY <= viewBottom;
            for (Row row : rows) {
                int ry = baseY + row.y();
                if (ry + row.height() < viewTop || ry > viewBottom) continue;

                if (row instanceof TextRow tr) {
                    if (tr.stripeColor() != 0) {
                        graphics.fill(left + 13, ry - 1, left + 15, ry + tr.height(), tr.stripeColor());
                    }
                    if (tr.codeBg()) {
                        graphics.fill(contentLeft - 1, ry - 1, contentRight, ry + tr.height() - 1, 0x78070C14);
                    }
                    if (tr.text() != FormattedCharSequence.EMPTY) {
                        int rowX = contentLeft + tr.indent();
                        if (mouseInViewport && contextMenu == null && linkAtRow(tr, rowX, ry, mouseX, mouseY) != null) {
                            graphics.fill(rowX - 2, ry - 1, Math.min(contentRight, rowX + font.width(tr.text()) + 2), ry + tr.height() - 1, 0x2658C4FF);
                        }
                        graphics.drawString(font, tr.text(), rowX, ry, tr.color());
                    }
                } else if (row instanceof TraceHeaderRow thr) {
                    renderTraceHeader(graphics, thr, contentLeft - 4, ry, cardWidth + 4, mouseX, mouseY, mouseInViewport);
                } else if (row instanceof TraceStepRow tsr) {
                    renderTraceStep(graphics, tsr, contentLeft, ry, cardWidth);
                } else if (row instanceof TpCardRow tcr) {
                    if (tcr.stripeColor() != 0) graphics.fill(left + 13, ry - 2, left + 15, ry + tcr.height() + 2, tcr.stripeColor());
                    renderTpCard(graphics, tcr.card(), contentLeft, ry, cardWidth, mouseX, mouseY, mouseInViewport);
                } else if (row instanceof CommandCardRow ccr) {
                    if (ccr.stripeColor() != 0) graphics.fill(left + 13, ry - 2, left + 15, ry + ccr.height() + 2, ccr.stripeColor());
                    renderCommandCard(graphics, ccr.card(), contentLeft, ry, cardWidth, mouseX, mouseY, mouseInViewport);
                } else if (row instanceof ItemsCardRow icr) {
                    if (icr.stripeColor() != 0) graphics.fill(left + 13, ry - 2, left + 15, ry + icr.height() + 2, icr.stripeColor());
                    renderItemsCard(graphics, icr, contentLeft, ry, cardWidth, mouseX, mouseY, mouseInViewport);
                } else if (row instanceof ExtensionRow extension) {
                    var card=extension.card();
                    var renderer=top.goldgom.aibotassist.api.client.AgentClientExtensions.card(card.type());
                    graphics.enableScissor(contentLeft,ry,contentLeft+cardWidth,ry+extension.height());
                    graphics.pose().pushPose();
                    try {
                        graphics.pose().translate(contentLeft,ry,0);
                        if(renderer==null) graphics.drawString(font,Component.translatable("aibotassist.ext.unavailable",card.type()),2,2,0xffcccccc);
                        else {
                            renderer.draw(card.data(),graphics,cardWidth,mouseInViewport?mouseX-contentLeft:-1,mouseInViewport?mouseY-ry:-1);
                            activeRegions.add(new ClickRegion(contentLeft,ry,cardWidth,extension.height(),(mx,my)->{
                                if(top.goldgom.aibotassist.api.client.AgentClientExtensions.card(card.type())!=renderer)return;
                                try { renderer.click(card.data(),cardWidth,mx.intValue()-contentLeft,my.intValue()-ry); }
                                catch(RuntimeException | LinkageError e) {showToast(AgentUi.tr("ext.invalid").getString());}
                            }));
                        }
                    } catch(RuntimeException | LinkageError e) {
                        graphics.drawString(font,AgentUi.tr("ext.invalid"),2,2,0xffddaa88);
                    } finally {graphics.pose().popPose();graphics.disableScissor();}
                } else if (row instanceof GuideRow gr) {
                    var s=gr.spec();
                    String label=Component.translatable("aibotassist.guide."+s.type()).getString()+"   "+
                        (s.title().isBlank()?GuideRecipes.stack(s.item()).getHoverName().getString():s.title());
                    drawActionPill(graphics,font.plainSubstrByWidth(label,cardWidth-16),contentLeft,ry,cardWidth,22,
                        0xff273e50,0xff31526a,0xffbee7ef,mouseX,mouseY,mouseInViewport,()->openGuide(s));
                } else if (row instanceof RecipeCardRow rcr) {
                    if (rcr.stripeColor() != 0) graphics.fill(left + 13, ry - 2, left + 15, ry + rcr.height() + 2, rcr.stripeColor());
                    renderRecipeCard(graphics, rcr, contentLeft, ry, cardWidth, mouseX, mouseY, mouseInViewport);
                }
            }
        }
        graphics.flush();
        graphics.disableScissor();

        // Scrollbar & jump-to-latest pill
        if (totalContentHeight > viewportHeight()) {
            int track = logBottom - logTop - 8;
            int thumb = Math.max(14, track * viewportHeight() / Math.max(1, totalContentHeight));
            int max = Math.max(1, maxScrollPx());
            int thumbY = logTop + 4 + (track - thumb) * (max - scrollPx) / max;
            graphics.fill(right - 13, logTop + 4, right - 10, logBottom - 4, 0x352B4159);
            int thumbColor = draggingScroll ? 0xFFE2F1FF : 0xB87AB8E2;
            graphics.fill(right - 13, thumbY, right - 10, thumbY + thumb, thumbColor);
            if (scrollPx > 8) {
                String jump = AgentUi.tr("chat.jump_latest").getString();
                int jw = font.width(jump) + 10;
                int jx = right - 18 - jw;
                int jy = logBottom - 17;
                graphics.fill(jx, jy, jx + jw, jy + 13, 0xD81B324B);
                graphics.fill(jx, jy, jx + jw, jy + 1, AgentUi.ACCENT_BLUE);
                graphics.drawString(font, jump, jx + 5, jy + 3, 0xFFD9EEFF, false);
            }
        }

        // Footer hint or action toast
        boolean hasToast = System.currentTimeMillis() < toastUntil && !toastText.isBlank();
        Component footer = hasToast ? Component.literal(toastText) : AgentUi.tr("chat.hint");
        int footerColor = hasToast ? AgentUi.ACCENT_GREEN : 0xFF93A5BB;
        if (sharedLoginWarning()) graphics.drawWordWrap(font,AgentUi.tr("chat.memory_privacy"),left+12,logBottom+2,right-left-24,0xffffc785);
        AgentUi.drawClipped(graphics, footer, left + 12, height - 17, right - left - 24, footerColor);

        // Render IME mode pill & floating candidate bar above widgets
        ime.render(graphics, font, width, height, mouseX, mouseY, getFocused());

        // Render header provider pill tooltip if hovered
        if (!ime.overlapsOverlay(mouseX, mouseY) && headerBadgeW > 0
                && mouseX >= headerBadgeX && mouseX <= headerBadgeX + headerBadgeW
                && mouseY >= headerBadgeY && mouseY <= headerBadgeY + 13) {
            graphics.renderTooltip(font, AgentUi.tr("chat.switch_provider_tip"), mouseX, mouseY);
        }

        // Render item hover tooltip outside scissor so it is never clipped, unless occluded by active IME bar
        if (!ime.overlapsOverlay(mouseX, mouseY) && mouseX >= left + 9 && mouseX <= right - 9 && mouseY >= viewTop && mouseY <= viewBottom) {
            for (HoverSlot slot : activeHoverSlots) {
                if (slot.contains(mouseX, mouseY) && !slot.stack().isEmpty()) {
                    List<Component> lines = new ArrayList<>();
                    if (slot.stack().is(Items.BARRIER) && !slot.rawId().equals("minecraft:barrier")) {
                        lines.add(Component.literal(slot.rawId()).withStyle(ChatFormatting.YELLOW));
                    } else {
                        lines.add(slot.stack().getHoverName());
                        lines.add(Component.literal(slot.rawId()).withStyle(ChatFormatting.DARK_GRAY));
                    }
                    if (slot.count() > 1) {
                        lines.add(AgentUi.tr("card.count_tip", slot.count()).copy().withStyle(ChatFormatting.AQUA));
                    }
                    lines.add(Component.translatable("aibotassist.guide.shift_recipe").withStyle(ChatFormatting.AQUA));
                    lines.add(AgentUi.tr("card.click_copy_id").copy().withStyle(ChatFormatting.GRAY));
                    graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
                    break;
                }
            }
            if (contextMenu == null) {
                String hoveredLink = findLinkUrlAt(mouseX, mouseY);
                if (hoveredLink != null) {
                    List<Component> tip = List.of(
                        Component.literal(ChatLinks.ellipsize(hoveredLink, 72)).withStyle(ChatFormatting.AQUA),
                        AgentUi.tr("chat.link_hover_tip").copy().withStyle(ChatFormatting.GRAY)
                    );
                    graphics.renderComponentTooltip(font, tip, mouseX, mouseY);
                }
            }
        }

        if (contextMenu != null) {
            renderContextMenu(graphics, mouseX, mouseY);
        }
    }

    private void renderTraceHeader(
        GuiGraphics g, TraceHeaderRow row, int x, int y, int w, int mx, int my, boolean mouseInViewport
    ) {
        AgentChatState.TurnTrace t = row.trace();
        boolean active = t.active();
        int accent = switch (t.phase()) {
            case FAILED -> AgentUi.ACCENT_AMBER;
            case CANCELLED -> 0xFF93A5BB;
            case COMPLETED -> AgentUi.ACCENT_GREEN;
            default -> 0xFF7CCBFF;
        };
        boolean hover = mouseInViewport && mx >= x && mx <= x + w && my >= y && my <= y + row.height();
        g.fill(x, y, x + w, y + row.height(), hover ? 0x881A2E46 : 0x62132234);
        g.fill(x, y, x + 2, y + row.height(), accent);

        long endMs = active ? System.currentTimeMillis() : t.updated();
        long secs = Math.max(0L, (endMs - t.started()) / 1000L);
        String chevron = t.steps().isEmpty() ? "• " : (row.expanded() ? "▾ " : "▸ ");

        String phasePrefix = "";
        if (active) {
            phasePrefix = switch (t.phase()) {
                case PREPARING -> AgentUi.tr("status.preparing").getString() + " · ";
                case THINKING -> {
                    int pings = ClientMod.chat.livePings();
                    long rxBytes = ClientMod.chat.liveDataBytes();
                    if (rxBytes > 0) {
                        String kb = String.format(java.util.Locale.ROOT, "%.1f KB", rxBytes / 1024.0);
                        yield AgentUi.tr("trace.streaming_alive", kb).getString() + " · ";
                    } else if (pings > 0) {
                        yield AgentUi.tr("trace.thinking_alive", pings).getString() + " · ";
                    }
                    yield AgentUi.tr("status.thinking").getString() + " · ";
                }
                case WAITING -> AgentUi.tr("status.waiting").getString() + " · ";
                case TOOL -> AgentUi.tr("status.tool", toolDisplayName(t.activeTool())).getString() + " · ";
                default -> "";
            };
        } else if (t.phase() == AgentChatState.Phase.FAILED) {
            phasePrefix = AgentUi.tr("trace.failed").getString() + " · ";
        } else if (t.phase() == AgentChatState.Phase.CANCELLED) {
            phasePrefix = AgentUi.tr("status.cancelled").getString() + " · ";
        }

        String toolChain = summarizeDistinctTools(t.steps());
        int turns = Math.max(active ? 1 : 0, t.modelTurns());
        String metrics = AgentUi.tr("status.details", turns, t.toolCalls(), secs).getString();
        String full = chevron + phasePrefix + metrics + (toolChain.isEmpty() ? "" : "  [" + toolChain + "]");

        String toggleHint = t.steps().isEmpty() ? "" : AgentUi.tr(row.expanded() ? "trace.collapse" : "trace.expand").getString();
        int hintW = toggleHint.isEmpty() ? 0 : font.width(toggleHint) + 10;
        AgentUi.drawClipped(g, Component.literal(full), x + 6, y + 4, Math.max(30, w - 12 - hintW), active ? 0xFFD9EEFF : 0xFFC5D5E8);
        if (hintW > 0 && w > 120) {
            g.drawString(font, toggleHint, x + w - hintW + 4, y + 4, hover ? 0xFF8ED0FF : 0xFF839AB2, false);
        }

        if (!t.steps().isEmpty()) {
            String id = t.id();
            activeRegions.add(new ClickRegion(x, y, w, row.height(), () -> {
                if (!expandedTraces.remove(id)) expandedTraces.add(id);
            }));
        }
    }

    private void renderTraceStep(GuiGraphics g, TraceStepRow row, int x, int y, int w) {
        AgentChatState.ToolStep s = row.step();
        g.fill(x + 2, y - 1, x + 3, y + row.height(), 0x554E7396);
        String branch = row.last() ? "└─ " : "├─ ";
        String toolLabel = toolDisplayName(s.tool());
        String argPart = s.argHint() == null || s.argHint().isEmpty() ? "" : " (" + s.argHint() + ")";
        String stLower = s.status() == null ? "" : s.status().toLowerCase(Locale.ROOT);
        boolean ok = !stLower.startsWith("rejected") && !stLower.startsWith("failed") && !stLower.startsWith("error");
        String statusBadge = (ok ? "✓ " : "! ") + s.status() + " · " + s.durationMs() + "ms";
        int maxRightW = Math.max(60, w * 55 / 100);
        String clippedBadge = font.plainSubstrByWidth(statusBadge, maxRightW);
        int rightW = font.width(clippedBadge) + 8;
        String leftText = branch + AgentUi.tr("trace.round", s.turn()).getString() + " · " + toolLabel + argPart;
        AgentUi.drawClipped(g, Component.literal(leftText), x + 8, y + 1, Math.max(30, w - rightW - 12), 0xFFAEC0D6);
        if (w > rightW + 50) {
            g.drawString(font, clippedBadge, x + w - rightW, y + 1, ok ? 0xFF7BE3B3 : AgentUi.ACCENT_AMBER, false);
        }
    }

    private String summarizeDistinctTools(List<AgentChatState.ToolStep> steps) {
        if (steps == null || steps.isEmpty()) return "";
        List<String> names = new ArrayList<>();
        for (var s : steps) {
            String label = toolDisplayName(s.tool());
            if (names.isEmpty() || !names.getLast().equals(label)) {
                names.add(label);
            }
            if (names.size() >= 4) break;
        }
        String joined = String.join(" → ", names);
        return steps.size() > 4 && names.size() == 4 ? joined + "…" : joined;
    }

    private static String toolDisplayName(String tool) {
        if (tool == null || tool.isBlank()) return "";
        return AgentUi.tr("tool." + tool).getString();
    }

    private void renderTpCard(
        GuiGraphics g, ChatCards.TpCard card, int x, int y, int w, int mx, int my, boolean mouseInViewport
    ) {
        drawCardBox(g, x, y, w, 28, 0xFF3FA9F5);
        ItemStack icon = new ItemStack(Items.ENDER_PEARL);
        g.renderItem(icon, x + 6, y + 6);

        String coords = ChatCards.formatCoord(card.x()) + ", " + ChatCards.formatCoord(card.y()) + ", " + ChatCards.formatCoord(card.z());
        String title = card.title().isEmpty() ? AgentUi.tr("card.tp_default").getString() : card.title();
        String dimTag = card.dimension().isEmpty() ? "" : " (" + card.dimension().replace("minecraft:", "") + ")";

        int btnCopyW = 38;
        int btnTpW = 42;
        int btnsTotal = btnCopyW + btnTpW + 12;
        AgentUi.drawClipped(g, Component.literal(title).withStyle(ChatFormatting.BOLD), x + 26, y + 4, Math.max(30, w - btnsTotal - 30), AgentUi.TEXT_PRIMARY);
        AgentUi.drawClipped(g, Component.literal("XYZ: " + coords + dimTag), x + 26, y + 15, Math.max(30, w - btnsTotal - 30), 0xFF8BE9FD);

        int tpX = x + w - btnCopyW - btnTpW - 8;
        int copyX = x + w - btnCopyW - 4;
        drawActionPill(g, AgentUi.tr("card.tp_btn").getString(), tpX, y + 6, btnTpW, 16, 0xFF1F5F8B, 0xFF2B7CB3, 0xFFEAF7FF, mx, my, mouseInViewport, () -> {
            if (minecraft.player != null && minecraft.player.connection != null) {
                String curDim = minecraft.level != null ? minecraft.level.dimension().location().toString() : "";
                String cmd = ChatCards.buildTeleportCommand(card, curDim);
                minecraft.player.connection.sendCommand(cmd);
                showToast(AgentUi.tr("card.tp_sent", coords).getString());
            }
        });
        drawActionPill(g, AgentUi.tr("chat.copy").getString(), copyX, y + 6, btnCopyW, 16, 0xFF1E2F42, 0xFF2B435E, 0xFFCFE2F7, mx, my, mouseInViewport, () -> {
            String rawCoords = ChatCards.formatCoord(card.x()) + " " + ChatCards.formatCoord(card.y()) + " " + ChatCards.formatCoord(card.z());
            minecraft.keyboardHandler.setClipboard(rawCoords);
            showToast(AgentUi.tr("card.copied_value", rawCoords).getString());
        });
    }

    private void renderCommandCard(
        GuiGraphics g, ChatCards.CommandCard card, int x, int y, int w, int mx, int my, boolean mouseInViewport
    ) {
        boolean allowed = ChatCards.canDirectExecute(card.command());
        drawCardBox(g, x, y, w, 28, allowed ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER);
        g.renderItem(new ItemStack(allowed ? Items.COMMAND_BLOCK : Items.WRITABLE_BOOK), x + 6, y + 6);

        String title = card.title().isEmpty() ? AgentUi.tr("card.cmd_default").getString() : card.title();
        int btnFillW = 38;
        int btnRunW = allowed ? 42 : 0;
        int btnsTotal = btnFillW + btnRunW + 12;

        AgentUi.drawClipped(g, Component.literal(title).withStyle(ChatFormatting.BOLD), x + 26, y + 4, Math.max(30, w - btnsTotal - 30), AgentUi.TEXT_PRIMARY);
        AgentUi.drawClipped(g, Component.literal(card.command()), x + 26, y + 15, Math.max(30, w - btnsTotal - 30), 0xFFA6E3FF);

        if (allowed) {
            int runX = x + w - btnFillW - btnRunW - 8;
            drawActionPill(g, AgentUi.tr("card.run_btn").getString(), runX, y + 6, btnRunW, 16, 0xFF1B5E49, 0xFF257D61, 0xFFE6FFF5, mx, my, mouseInViewport, () -> {
                if (minecraft.player != null && minecraft.player.connection != null) {
                    minecraft.player.connection.sendCommand(ChatCards.stripSlash(card.command()));
                    showToast(AgentUi.tr("card.cmd_sent", card.command()).getString());
                }
            });
        }
        int fillX = x + w - btnFillW - 4;
        drawActionPill(g, AgentUi.tr("card.suggest_btn").getString(), fillX, y + 6, btnFillW, 16, 0xFF1E2F42, 0xFF2B435E, 0xFFCFE2F7, mx, my, mouseInViewport, () -> {
            saveDraft();
            minecraft.setScreen(new ChatScreen(card.command()));
        });
    }

    private void renderItemsCard(
        GuiGraphics g, ItemsCardRow row, int x, int y, int w, int mx, int my, boolean mouseInViewport
    ) {
        ChatCards.ItemsCard card = row.card();
        drawCardBox(g, x, y, w, row.height(), 0xFF6CC4A1);
        String title = card.title().isEmpty() ? AgentUi.tr("card.items_default").getString() : card.title();
        AgentUi.drawClipped(g, Component.literal(title).withStyle(ChatFormatting.BOLD), x + 8, y + 5, w - 62, AgentUi.TEXT_PRIMARY);

        drawActionPill(g, AgentUi.tr("chat.copy").getString(), x + w - 42, y + 3, 38, 14, 0xFF1E2F42, 0xFF2B435E, 0xFFCFE2F7, mx, my, mouseInViewport, () -> {
            StringBuilder sb = new StringBuilder();
            for (ChatCards.ItemEntry item : card.items()) {
                if (!sb.isEmpty()) sb.append(", ");
                sb.append(item.id()).append(" x").append(item.count());
            }
            minecraft.keyboardHandler.setClipboard(sb.toString());
            showToast(AgentUi.tr("chat.copied").getString());
        });

        int gridTop = y + 19;
        List<ChatCards.ItemEntry> list = card.items();
        int cellW = row.detailedRows() ? Math.max(120, (w - 16) / row.cols()) : 21;
        for (int i = 0; i < list.size(); i++) {
            ChatCards.ItemEntry entry = list.get(i);
            int r = i / row.cols();
            int c = i % row.cols();
            int sx = x + 8 + c * cellW;
            int sy = gridTop + r * 21;
            drawItemSlot(g, sx, sy, entry, mx, my, mouseInViewport);
            if (row.detailedRows()) {
                ItemStack st = resolveStack(entry.id());
                String itemName = !entry.label().isEmpty() ? entry.label() : st.getHoverName().getString();
                String text = itemName + " ×" + entry.count();
                AgentUi.drawClipped(g, Component.literal(text), sx + 22, sy + 5, Math.max(24, cellW - 26), 0xFFD9E6F5);
            }
        }
        if (!card.note().isEmpty()) {
            AgentUi.drawClipped(g, Component.literal(card.note()), x + 8, y + row.height() - 11, w - 16, AgentUi.TEXT_MUTED);
        }
    }

    private void renderRecipeCard(
        GuiGraphics g, RecipeCardRow row, int x, int y, int w, int mx, int my, boolean mouseInViewport
    ) {
        ChatCards.RecipeCard card = row.card();
        drawCardBox(g, x, y, w, row.height(), 0xFFE2A952);

        // Header with workstation icon
        ItemStack stationStack = resolveStack(card.station());
        if (!stationStack.isEmpty()) {
            g.renderItem(stationStack, x + 6, y + 3);
            registerSlotInteraction(x + 6, y + 3, 16, stationStack, card.station(), 1, mouseInViewport);
        }
        ItemStack outStack = resolveStack(card.result().id());
        String title = card.title().isEmpty() ? outStack.getHoverName().getString() : card.title();
        AgentUi.drawClipped(g, Component.literal(title).withStyle(ChatFormatting.BOLD), x + 25, y + 6, w - 34, AgentUi.TEXT_PRIMARY);

        if (card.smeltingLayout()) {
            int topY = y + 22;
            drawItemSlot(g, x + 10, topY, card.grid().getFirst(), mx, my, mouseInViewport);
            g.drawString(font, "+", x + 32, topY + 5, 0xFFFFB56B, false);
            drawItemSlot(g, x + 42, topY, card.fuel(), mx, my, mouseInViewport);
            g.drawString(font, "──▶", x + 66, topY + 5, 0xFF9EB0C7, false);
            drawResultSlot(g, x + 94, topY - 2, card.result(), mx, my, mouseInViewport);

            int infoX = x + 126;
            if (infoX + 40 < x + w - 6) {
                String outDesc = outStack.getHoverName().getString() + " ×" + Math.max(1, card.result().count());
                AgentUi.drawClipped(g, Component.literal(outDesc), infoX, topY + 2, x + w - infoX - 8, 0xFFEAF4FF);
                String stationLabel = stationStack.getHoverName().getString() + (card.note().isEmpty() ? "" : " · " + card.note());
                AgentUi.drawClipped(g, Component.literal(stationLabel), infoX, topY + 14, x + w - infoX - 8, AgentUi.TEXT_MUTED);
            }
            return;
        }

        // 3x3 Crafting grid
        int gridLeft = x + 10;
        int gridTop = y + 20;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                int idx = r * 3 + c;
                ChatCards.ItemEntry cell = idx < card.grid().size() ? card.grid().get(idx) : new ChatCards.ItemEntry("", 0, "");
                drawItemSlot(g, gridLeft + c * 18, gridTop + r * 18, cell, mx, my, mouseInViewport);
            }
        }
        int arrowX = gridLeft + 58;
        int arrowY = gridTop + 22;
        g.drawString(font, "──▶", arrowX, arrowY, 0xFF9EB0C7, false);
        drawResultSlot(g, arrowX + 28, gridTop + 16, card.result(), mx, my, mouseInViewport);

        // Right-side ingredient count summary
        int summaryX = arrowX + 58;
        if (summaryX + 50 < x + w - 6) {
            List<String> sum = row.summaryLines();
            for (int i = 0; i < sum.size(); i++) {
                AgentUi.drawClipped(g, Component.literal("• " + sum.get(i)), summaryX, gridTop + 2 + i * 12, x + w - summaryX - 8, 0xFFC5D5E8);
            }
        }
    }

    private void drawCardBox(GuiGraphics g, int x, int y, int w, int h, int accentColor) {
        g.fill(x, y, x + w, y + h, 0x98111C2B);
        g.fill(x, y, x + w, y + 1, 0x504E7396);
        g.fill(x, y + h - 1, x + w, y + h, 0x504E7396);
        g.fill(x, y, x + 2, y + h, accentColor);
        g.fill(x + w - 1, y, x + w, y + h, 0x504E7396);
    }

    private void drawItemSlot(
        GuiGraphics g, int x, int y, ChatCards.ItemEntry entry, int mx, int my, boolean mouseInViewport
    ) {
        boolean hover = mouseInViewport && mx >= x && mx < x + 18 && my >= y && my < y + 18;
        g.fill(x, y, x + 18, y + 18, hover ? 0xD01F344D : 0xB80A1018);
        g.fill(x, y, x + 18, y + 1, 0x663A5A7C);
        g.fill(x, y + 17, x + 18, y + 18, 0x663A5A7C);
        g.fill(x, y, x + 1, y + 18, 0x663A5A7C);
        g.fill(x + 17, y, x + 18, y + 18, 0x663A5A7C);

        if (entry == null || entry.empty()) return;
        ItemStack stack = resolveStack(entry.id());
        g.renderItem(stack, x + 1, y + 1);
        String countLabel = ChatCards.formatCount(entry.count());
        if (!countLabel.isEmpty()) {
            g.renderItemDecorations(font, stack, x + 1, y + 1, countLabel);
        }
        registerSlotInteraction(x, y, 18, stack, entry.id(), entry.count(), mouseInViewport);
    }

    private void drawResultSlot(
        GuiGraphics g, int x, int y, ChatCards.ItemEntry result, int mx, int my, boolean mouseInViewport
    ) {
        boolean hover = mouseInViewport && mx >= x && mx < x + 22 && my >= y && my < y + 22;
        g.fill(x, y, x + 22, y + 22, hover ? 0xD8243E5C : 0xC80D1622);
        g.fill(x, y, x + 22, y + 1, 0xAAE2A952);
        g.fill(x, y + 21, x + 22, y + 22, 0xAAE2A952);
        g.fill(x, y, x + 1, y + 22, 0xAAE2A952);
        g.fill(x + 21, y, x + 22, y + 22, 0xAAE2A952);

        if (result == null || result.empty()) return;
        ItemStack stack = resolveStack(result.id());
        g.renderItem(stack, x + 3, y + 3);
        String countLabel = ChatCards.formatCount(result.count());
        if (!countLabel.isEmpty()) {
            g.renderItemDecorations(font, stack, x + 3, y + 3, countLabel);
        }
        registerSlotInteraction(x, y, 22, stack, result.id(), result.count(), mouseInViewport);
    }

    private void registerSlotInteraction(
        int x, int y, int size, ItemStack stack, String rawId, int count, boolean mouseInViewport
    ) {
        activeHoverSlots.add(new HoverSlot(x, y, size, stack, rawId, count));
        if (mouseInViewport && rawId != null && !rawId.isBlank()) {
            activeRegions.add(new ClickRegion(x, y, size, size, () -> {
                if (hasShiftDown() && !GuideRecipes.stack(rawId).isEmpty()) {
                    openGuide(new GuideSpec("recipe_view",rawId,Math.clamp(count,1,65536),"","",List.of()));
                    return;
                }
                minecraft.keyboardHandler.setClipboard(rawId);
                showToast(AgentUi.tr("card.copied_value", rawId).getString());
            }));
        }
    }

    private void drawActionPill(
        GuiGraphics g, String label, int x, int y, int w, int h,
        int bg, int hoverBg, int fg, int mx, int my, boolean mouseInViewport, Runnable onClick
    ) {
        boolean hover = mouseInViewport && mx >= x && mx <= x + w && my >= y && my <= y + h;
        g.fill(x, y, x + w, y + h, hover ? hoverBg : bg);
        g.fill(x, y, x + w, y + 1, 0x668ED0FF);
        int tw = font.width(label);
        g.drawString(font, label, x + Math.max(2, (w - tw) / 2), y + (h - 8) / 2, fg, false);
        activeRegions.add(new ClickRegion(x, y, w, h, onClick));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if(guide!=null){guide.mouseClicked(mouseX, mouseY, button);return true;}
        if (ime.onMouseClicked(getFocused(), mouseX, mouseY, button, () -> {
            if (input != null) setFocused(input);
        })) {
            return true;
        }
        if (contextMenu != null) {
            if (button == 0 && handleContextMenuClick(mouseX, mouseY)) {
                return true;
            }
            contextMenu = null;
            if (button == 0) return true;
        }
        if (button == 1 && mouseX >= left + 9 && mouseX <= right - 9 && mouseY >= logTop + 3 && mouseY <= logBottom - 3) {
            String rightClickedLink = findLinkUrlAt(mouseX, mouseY);
            int docY = (int) Math.round(mouseY - lastRenderedBaseY);
            for (var span : messageSpans) {
                if (docY >= span.yStart() && docY <= span.yEnd() && !span.copyText().isBlank()) {
                    contextMenu = new ContextMenuState((int) mouseX, (int) mouseY, span.copyText(), rightClickedLink);
                    return true;
                }
            }
        }
        if (button == 0) {
            if (sidebarVisible) {
                for (int i = sidebarRegions.size() - 1; i >= 0; i--) {
                    ClickRegion r = sidebarRegions.get(i);
                    if (r.contains(mouseX, mouseY)) {
                        r.action().accept(mouseX, mouseY);
                        return true;
                    }
                }
            }
            if (headerBadgeW > 0 && mouseX >= headerBadgeX && mouseX <= headerBadgeX + headerBadgeW
                    && mouseY >= headerBadgeY && mouseY <= headerBadgeY + 13) {
                openModelSwitcher();
                return true;
            }
            if (overComposerHandle(mouseX, mouseY)) {
                long now = System.currentTimeMillis();
                if (now - lastHandleClick < 350L) {
                    composerHeight = ComposerLayout.expanded(composerHeight) ? ComposerLayout.COMPACT_HEIGHT : COMPOSER_DEFAULT_EXPANDED;
                    applyComposerLayout();
                    lastHandleClick = 0L;
                    finishComposerResize();
                } else {
                    lastHandleClick = now;
                    draggingComposer = true;
                }
                return true;
            }
            if (totalContentHeight > viewportHeight()) {
                if (scrollPx > 8) {
                    String jump = AgentUi.tr("chat.jump_latest").getString();
                    int jw = font.width(jump) + 10;
                    int jx = right - 18 - jw;
                    int jy = logBottom - 17;
                    if (mouseX >= jx && mouseX <= jx + jw && mouseY >= jy && mouseY <= jy + 13) {
                        scrollPx = 0;
                        return true;
                    }
                }
                if (mouseX >= right - 16 && mouseX <= right - 8 && mouseY >= logTop + 2 && mouseY <= logBottom - 2) {
                    draggingScroll = true;
                    scrollFromMouseY(mouseY);
                    return true;
                }
            }
            if (mouseX >= left + 9 && mouseX <= right - 14 && mouseY >= logTop + 3 && mouseY <= logBottom - 3) {
                // Reverse iterate so buttons inside cards win over outer areas
                for (int i = activeRegions.size() - 1; i >= 0; i--) {
                    ClickRegion r = activeRegions.get(i);
                    if (r.contains(mouseX, mouseY)) {
                        r.action().accept(mouseX,mouseY);
                        return true;
                    }
                }
                String clickedLink = findLinkUrlAt(mouseX, mouseY);
                if (clickedLink != null) {
                    if (hasShiftDown()) {
                        minecraft.keyboardHandler.setClipboard(clickedLink);
                        showToast(AgentUi.tr("card.copied_value", ChatLinks.ellipsize(clickedLink, 44)).getString());
                    } else {
                        openExternalLink(clickedLink);
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private String linkAtRow(TextRow tr, int rowX, int ry, double mx, double my) {
        if (my < ry || my >= ry + tr.height()) return null;
        int localX = (int) Math.floor(mx) - rowX;
        if (localX < 0 || localX >= font.width(tr.text())) return null;
        Style style = font.getSplitter().componentStyleAtWidth(tr.text(), localX);
        if (style != null && style.getClickEvent() != null
                && style.getClickEvent().getAction() == net.minecraft.network.chat.ClickEvent.Action.OPEN_URL) {
            return style.getClickEvent().getValue();
        }
        return null;
    }

    private String findLinkUrlAt(double mx, double my) {
        if (mx < left + 9 || mx > right - 14 || my < lastRenderedViewTop || my > lastRenderedViewBottom) return null;
        for (Row row : rows) {
            if (!(row instanceof TextRow tr) || tr.text() == FormattedCharSequence.EMPTY) continue;
            int ry = lastRenderedBaseY + row.y();
            String url = linkAtRow(tr, lastRenderedContentLeft + tr.indent(), ry, mx, my);
            if (url != null) return url;
        }
        return null;
    }

    private void openExternalLink(String rawUrl) {
        String safe = ChatLinks.sanitizeHttpUrl(rawUrl);
        if (safe == null) return;
        java.net.URI uri;
        try {
            uri = new java.net.URI(safe);
        } catch (Exception ex) {
            return;
        }
        if (!minecraft.options.chatLinks().get()) {
            showToast(AgentUi.tr("chat.links_disabled").getString());
            return;
        }
        saveDraft();
        if (minecraft.options.chatLinksPrompt().get()) {
            minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmLinkScreen(confirmed -> {
                if (confirmed) net.minecraft.Util.getPlatform().openUri(uri);
                minecraft.setScreen(this);
            }, safe, false));
        } else {
            net.minecraft.Util.getPlatform().openUri(uri);
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if(guide!=null){guide.mouseDragged(mouseX, mouseY, button, dragX, dragY);return true;}
        if (draggingComposer && button == 0) {
            composerHeight = (int) Math.round(composerBottom - mouseY);
            applyComposerLayout();
            return true;
        }
        if (draggingScroll && button == 0) {
            scrollFromMouseY(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if(guide!=null){guide.mouseReleased(mouseX, mouseY, button);return true;}
        if (button == 0) draggingScroll = false;
        if (button == 0 && draggingComposer) {
            draggingComposer = false;
            finishComposerResize();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    /** Re-lays out hero cards that depend on the chat viewport height, keeping the caret and focus. */
    private void finishComposerResize() {
        if (input == null) return;
        int cursor = input.getCursorPosition();
        boolean focused = input.isFocused();
        if (rows.isEmpty()) {
            saveDraft();
            rebuildWidgets();
        }
        input.setCursorPosition(Math.min(cursor, input.getValue().length()));
        input.setHighlightPos(input.getCursorPosition());
        if (focused || rows.isEmpty()) setFocused(input);
    }

    private void scrollFromMouseY(double mouseY) {
        int track = Math.max(1, logBottom - logTop - 8);
        double ratio = Math.max(0.0, Math.min(1.0, (mouseY - (logTop + 4)) / track));
        scrollPx = clampScrollPx((int) Math.round((1.0 - ratio) * maxScrollPx()));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if(guide!=null){guide.mouseScrolled(mouseX, mouseY, horizontal, vertical);return true;}
        if (ime.onMouseScrolled(mouseX, mouseY, vertical)) {
            return true;
        }
        if (sidebarVisible && mouseX >= sideLeft && mouseX <= sideRight && mouseY >= logTop && mouseY <= height - 28) {
            sidebarScroll = Math.max(0, sidebarScroll - (int) Math.signum(vertical));
            return true;
        }
        if (mouseX >= left && mouseX <= right && mouseY >= logTop && mouseY <= logBottom) {
            scrollPx = clampScrollPx(scrollPx + (int) Math.round(vertical * 28));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if(guide!=null){guide.keyPressed(key, scan, modifiers);return true;}
        if (ime.onKeyPressed(getFocused(), key, scan, modifiers)) {
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && contextMenu != null) {
            contextMenu = null;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && renamingSessionId != null) {
            renamingSessionId = null;
            rebuildWidgets();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (renameBox != null && renameBox.isFocused()) {
                commitInlineRename();
                return true;
            }
            if (!ClientMod.isBusy()) submit();
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP && input != null && input.isFocused() && input.getValue().isEmpty()) {
            String prev = lastUserMessage();
            if (!prev.isEmpty()) {
                input.setValue(prev);
                input.moveCursorToEnd(false);
                ClientMod.chat.draft(prev);
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_PAGE_DOWN) {
            scrollPx = clampScrollPx(scrollPx + (key == GLFW.GLFW_KEY_PAGE_UP ? 1 : -1) * viewportHeight());
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            scrollPx = maxScrollPx();
            return true;
        }
        if (key == GLFW.GLFW_KEY_END && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            scrollPx = 0;
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if(guide!=null){guide.keyReleased(key, scan, modifiers);return true;}
        if (ime.onKeyReleased(getFocused(), key, scan, modifiers)) {
            return true;
        }
        return super.keyReleased(key, scan, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if(guide!=null){guide.charTyped(codePoint, modifiers);return true;}
        if (ime.onCharTyped(getFocused(), codePoint, modifiers)) {
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    private String[] contextMenuItems() {
        if (contextMenu != null && contextMenu.linkUrl() != null) {
            return new String[]{
                AgentUi.tr("chat.ctx_copy_link").getString(),
                AgentUi.tr("chat.ctx_copy_msg").getString(),
                AgentUi.tr("chat.ctx_quote_input").getString(),
                AgentUi.tr("chat.ctx_copy_all").getString()
            };
        }
        return new String[]{
            AgentUi.tr("chat.ctx_copy_msg").getString(),
            AgentUi.tr("chat.ctx_quote_input").getString(),
            AgentUi.tr("chat.ctx_copy_all").getString()
        };
    }

    private int contextMenuWidth(String[] items) {
        int w = 92;
        for (String s : items) w = Math.max(w, font.width(s) + 16);
        return w;
    }

    private void renderContextMenu(GuiGraphics g, int mx, int my) {
        String[] items = contextMenuItems();
        int menuW = contextMenuWidth(items), itemH = 16, menuH = items.length * itemH + 4;
        int x = Math.clamp(contextMenu.x(), left + 6, Math.max(left + 6, right - menuW - 6));
        int y = Math.clamp(contextMenu.y(), logTop + 4, Math.max(logTop + 4, height - menuH - 8));

        g.pose().pushPose();
        g.pose().translate(0f, 0f, 320f);
        g.fill(x - 1, y - 1, x + menuW + 1, y + menuH + 1, 0xFF56DCF5);
        g.fill(x, y, x + menuW, y + menuH, 0xF50E1926);
        for (int i = 0; i < items.length; i++) {
            int iy = y + 2 + i * itemH;
            boolean hot = mx >= x + 2 && mx < x + menuW - 2 && my >= iy && my < iy + itemH;
            if (hot) g.fill(x + 2, iy, x + menuW - 2, iy + itemH, 0xFF1F3854);
            g.drawString(font, items[i], x + 8, iy + 4, hot ? 0xFFFFFFFF : 0xFFDCEAFB, false);
        }
        g.pose().popPose();
    }

    private boolean handleContextMenuClick(double mx, double my) {
        String[] items = contextMenuItems();
        int menuW = contextMenuWidth(items), itemH = 16, menuH = items.length * itemH + 4;
        int x = Math.clamp(contextMenu.x(), left + 6, Math.max(left + 6, right - menuW - 6));
        int y = Math.clamp(contextMenu.y(), logTop + 4, Math.max(logTop + 4, height - menuH - 8));
        if (mx < x || mx > x + menuW || my < y + 2 || my > y + menuH - 2) return false;
        int idx = (int) ((my - (y + 2)) / itemH);
        String selectedText = contextMenu.text();
        String linkUrl = contextMenu.linkUrl();
        contextMenu = null;
        if (linkUrl != null) {
            if (idx == 0) {
                minecraft.keyboardHandler.setClipboard(linkUrl);
                showToast(AgentUi.tr("card.copied_value", ChatLinks.ellipsize(linkUrl, 44)).getString());
                return true;
            }
            idx--;
        }
        if (idx == 0) {
            minecraft.keyboardHandler.setClipboard(selectedText);
            showToast(AgentUi.tr("chat.copied").getString());
        } else if (idx == 1) {
            String clean = selectedText.replaceAll("(?s)```card\\s*\\{.*?\\}\\s*```", "").trim();
            if (clean.isEmpty()) clean = selectedText.trim();
            if (clean.length() > 1900) clean = clean.substring(0, 1900);
            input.setValue(clean);
            input.moveCursorToEnd(false);
            ClientMod.chat.draft(clean);
            setFocused(input);
        } else if (idx == 2) {
            StringBuilder all = new StringBuilder();
            for (var m : ClientMod.chat.messages()) {
                if (m.role() == AgentChatState.Role.TRACE) continue;
                if (!all.isEmpty()) all.append("\n\n");
                String who = m.role() == AgentChatState.Role.USER
                    ? AgentUi.tr("chat.you").getString()
                    : (m.role() == AgentChatState.Role.ASSISTANT ? ClientMod.settings.name : AgentUi.tr("chat.notice").getString());
                all.append("[").append(who).append("] ").append(m.text());
            }
            minecraft.keyboardHandler.setClipboard(all.toString());
            showToast(AgentUi.tr("chat.copied_all").getString());
        }
        return true;
    }

    private void commitInlineRename() {
        if (renamingSessionId != null && renameBox != null) {
            ime.flushActiveCompositionToBox();
            ClientSessions.renameSession(renamingSessionId, renameBox.getValue());
        }
        renamingSessionId = null;
        rebuildWidgets();
    }

    private void renderSessionSidebar(GuiGraphics g, int mx, int my) {
        int sideW = sideRight - sideLeft;
        AgentUi.drawClipped(g, AgentUi.tr("chat.sessions_header").copy().withStyle(ChatFormatting.BOLD),
            sideLeft + 8, 15, Math.max(24, sideW - 58), AgentUi.TEXT_PRIMARY);

        if (!confirmDeleteId.isEmpty() && System.currentTimeMillis() > confirmDeleteUntil) {
            confirmDeleteId = "";
        }

        int listTop = logTop + (renamingSessionId != null ? 22 : 3);
        int listBottom = height - 30;
        var list = ClientSessions.sessions();
        String activeId = ClientSessions.activeSessionId();
        int rowH = 27;
        int visibleRows = Math.max(1, (listBottom - listTop) / rowH);
        sidebarScroll = Math.clamp(sidebarScroll, 0, Math.max(0, list.size() - visibleRows));

        g.enableScissor(sideLeft + 5, listTop, sideRight - 5, listBottom);
        try {
            for (int i = 0; i < visibleRows && sidebarScroll + i < list.size(); i++) {
                var s = list.get(sidebarScroll + i);
                boolean active = s.id().equals(activeId);
                int rx = sideLeft + 7;
                int rw = sideW - 14;
                int ry = listTop + i * rowH;
                boolean hover = mx >= rx && mx < rx + rw && my >= ry && my < ry + 25;

                g.fill(rx, ry, rx + rw, ry + 25, active ? 0xDD1C324B : (hover ? 0xCC16263A : 0x990F1A27));
                if (active) {
                    g.fill(rx, ry, rx + 3, ry + 25, 0xFF56DCF5);
                }

                int actionReserve = (hover || active) ? 28 : 4;
                String displayTitle = s.title();
                g.drawString(font, font.plainSubstrByWidth(displayTitle, Math.max(20, rw - 8 - actionReserve)),
                    rx + 6, ry + 4, active ? 0xFFFFFFFF : 0xFFD0DFEF, false);

                boolean confirming = s.id().equals(confirmDeleteId);
                String metaText = confirming
                    ? AgentUi.tr("chat.session_confirm_delete").getString()
                    : (s.messageCount() > 0
                        ? AgentUi.tr("chat.session_msg_count", s.messageCount()).getString()
                        : AgentUi.tr("chat.session_empty").getString());
                g.drawString(font, font.plainSubstrByWidth(metaText, rw - 10),
                    rx + 6, ry + 14, confirming ? 0xFFF5B855 : 0xFF7D95AF, false);

                final String targetId = s.id();
                final String currentTitle = s.title();
                final int msgCount = s.messageCount();
                sidebarRegions.add(new ClickRegion(rx, ry, rw, 25, () -> {
                    if (targetId.equals(ClientSessions.activeSessionId())) return;
                    if (ClientMod.isBusy()) {
                        showToast(AgentUi.tr("chat.session_busy_switch").getString());
                        return;
                    }
                    saveDraft();
                    if (ClientSessions.switchSession(targetId)) {
                        renamingSessionId = null;
                        confirmDeleteId = "";
                        waitingForSession = true;
                        expandedTraces.clear();
                        scrollPx = 0;
                    }
                }));

                if (hover || active) {
                    int editX = rx + rw - 26, delX = rx + rw - 13, iconY = ry + 3;
                    boolean hoverEdit = mx >= editX && mx < editX + 11 && my >= iconY && my < iconY + 11;
                    boolean hoverDel = mx >= delX && mx < delX + 11 && my >= iconY && my < iconY + 11;
                    g.fill(editX, iconY, editX + 11, iconY + 11, hoverEdit ? 0xFF2B4A6B : 0x66152436);
                    g.drawString(font, "✎", editX + 2, iconY + 1, 0xFFB8D8F8, false);
                    g.fill(delX, iconY, delX + 11, iconY + 11, hoverDel ? 0xFF6B2D35 : 0x66152436);
                    g.drawString(font, "×", delX + 3, iconY + 1, confirming ? 0xFFFFB74D : 0xFFF28B82, false);

                    sidebarRegions.add(new ClickRegion(editX, iconY, 11, 11, () -> {
                        renamingSessionId = targetId;
                        renamingDraft = currentTitle;
                        saveDraft();
                        rebuildWidgets();
                    }));
                    sidebarRegions.add(new ClickRegion(delX, iconY, 11, 11, () -> {
                        if (ClientMod.isBusy() && targetId.equals(ClientSessions.activeSessionId())) {
                            showToast(AgentUi.tr("chat.session_busy_delete").getString());
                            return;
                        }
                        if (msgCount > 0 && !targetId.equals(confirmDeleteId)) {
                            confirmDeleteId = targetId;
                            confirmDeleteUntil = System.currentTimeMillis() + 3000L;
                            return;
                        }
                        confirmDeleteId = "";
                        saveDraft();
                        if (ClientSessions.deleteSession(targetId)) {
                            renamingSessionId = null;
                            waitingForSession = !ClientSessions.ready();
                            draftScope = ClientSessions.chatScope();
                            cachedRevision = -1;
                            expandedTraces.clear();
                            scrollPx = 0;
                            if (input != null) input.setValue(ClientMod.chat.draft());
                        }
                    }));
                }
            }
        } finally {
            g.disableScissor();
        }

        String footer = AgentUi.tr("chat.sessions_footer", list.size(), ChatSessionStore.MAX_SESSIONS).getString();
        g.drawCenteredString(font, font.plainSubstrByWidth(footer, sideW - 10), (sideLeft + sideRight) / 2, height - 21, 0xFF7D97B2);
    }

    @Override
    public void tick() {
        super.tick();
        if (guide!=null) {guide.tick();return;}
        boolean nowConfigured = AgentUi.isConnectionConfigured();
        boolean nowBlankModel = !ClientServerApi.shared() && (ClientMod.settings.model == null || ClientMod.settings.model.isBlank());
        if (nowConfigured != lastConfiguredState || nowBlankModel != lastModelBlankState || ClientMod.survivalTier != lastSurvivalTier) {
            saveDraft();
            rebuildWidgets();
        }
    }

    @Override
    public void removed() {
        ime.flushActiveCompositionToBox();
        if (guide!=null){guide.removed();guide=null;}
        ime.onScreenRemoved();
        saveDraft();
        super.removed();
    }

    @Override
    public void onClose() {
        saveDraft();
        minecraft.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}

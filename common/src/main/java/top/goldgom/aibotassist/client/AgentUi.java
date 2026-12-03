package top.goldgom.aibotassist.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

public final class AgentUi {
    public static final int PANEL_BG = 0xEE0C141F;
    public static final int PANEL_INNER = 0x88080D15;
    public static final int PANEL_BORDER = 0x663A5A7C;
    public static final int ACCENT_BLUE = 0xFF4EA8DE;
    public static final int ACCENT_GREEN = 0xFF56D39A;
    public static final int ACCENT_AMBER = 0xFFFFB56B;
    public static final int TEXT_PRIMARY = 0xFFF2F6FC;
    public static final int TEXT_MUTED = 0xFF9EB0C7;

    public enum BrandState {
        EMBLEM,
        READY,
        WORKING,
        OFFLINE,
        FAILED
    }

    private AgentUi() {}

    public static Component tr(String key, Object... args) {
        return Component.translatable("aibotassist." + key, args);
    }

    public static boolean isConnectionConfigured() {
        return ClientServerApi.shared()
            ? ClientServerApi.policy().ready()
            : ClientMod.connection.ready();
    }

    public static boolean isReady() {
        boolean authReady = ClientServerApi.shared()
            ? ClientServerApi.policy().ready()
            : ClientMod.connection.ready() && !ClientMod.settings.model.isBlank();
        return authReady && ClientSessions.ready();
    }

    public static BrandState currentBrandState() {
        if (ClientMod.chat.work().phase() == AgentChatState.Phase.FAILED) return BrandState.FAILED;
        if (ClientMod.isBusy()) return BrandState.WORKING;
        return isReady() ? BrandState.READY : BrandState.OFFLINE;
    }

    public static Component status() {
        if (!ClientSessions.ready()) return tr("status.loading_session");
        var work = ClientMod.chat.work();
        if (work.phase() == AgentChatState.Phase.IDLE
                || ((work.phase() == AgentChatState.Phase.COMPLETED || work.phase() == AgentChatState.Phase.CANCELLED)
                    && System.currentTimeMillis() - work.updated() > 10000)) {
            if (!ClientServerApi.shared() && !ClientMod.connection.ready()) return tr("status.signed_out");
            if (ClientServerApi.shared() ? !ClientServerApi.policy().ready() : ClientMod.settings.model.isBlank()) return tr("status.model_missing");
            return tr("status.idle");
        }
        if (work.phase() == AgentChatState.Phase.TOOL) return tr("status.tool", tr("tool." + work.tool()));
        return tr("status." + work.phase().name().toLowerCase(java.util.Locale.ROOT));
    }

    public static int color() {
        if (ClientMod.chat.work().phase() == AgentChatState.Phase.FAILED) return ACCENT_AMBER;
        if (ClientMod.isBusy()) return 0xFF7CCBFF;
        return isReady() ? ACCENT_GREEN : 0xFF8795A8;
    }

    public static Component details() {
        var work = ClientMod.chat.work();
        String activeModel = ClientServerApi.shared() ? ClientServerApi.policy().model() : ClientMod.settings.model;
        if (work.started() == 0) {
            return Component.literal(activeModel == null || activeModel.isBlank() ? "—" : activeModel);
        }
        long end = work.active() ? System.currentTimeMillis() : work.updated();
        return tr("status.details", work.modelTurns(), work.toolCalls(), Math.max(0, (end - work.started()) / 1000));
    }

    public static String activeProviderLabel() {
        if (ClientServerApi.shared()) return tr("badge.shared").getString();
        if (ClientMod.settings == null) return "TokenNest";
        return ClientMod.settings.activeProvider().label;
    }

    public static String connectionBadgeText() {
        if (ClientServerApi.shared()) {
            String m = ClientServerApi.policy().model();
            return tr("badge.shared").getString() + (m.isBlank() ? "" : " · " + shortenModel(m));
        }
        if (!ClientMod.connection.ready()) return tr("badge.offline").getString();
        String provider = activeProviderLabel();
        String m = ClientMod.settings == null ? "" : ClientMod.settings.model;
        return (m == null || m.isBlank())
            ? provider + " · " + tr("badge.select_model").getString()
            : provider + " · " + shortenModel(m);
    }

    private static String shortenModel(String id) {
        return id.length() <= 24 ? id : id.substring(0, 22) + "…";
    }

    /** Renders a cohesive dark-slate glass card with subtle frame border and top accent line. */
    public static void drawPanel(GuiGraphics g, int left, int top, int right, int bottom) {
        g.fill(left, top, right, bottom, PANEL_BG);
        g.fill(left, top, right, top + 2, ACCENT_BLUE);
        g.fill(left, bottom - 1, right, bottom, PANEL_BORDER);
        g.fill(left, top + 2, left + 1, bottom - 1, PANEL_BORDER);
        g.fill(right - 1, top + 2, right, bottom - 1, PANEL_BORDER);
    }

    /** Draws a compact pill tag and returns its rendered pixel width. */
    public static int drawBadge(GuiGraphics g, String text, int x, int y, int bgColor, int fgColor) {
        var font = Minecraft.getInstance().font;
        int w = font.width(text) + 10;
        g.fill(x, y, x + w, y + 13, bgColor);
        g.fill(x, y, x + 2, y + 13, fgColor);
        g.drawString(font, text, x + 5, y + 3, fgColor, false);
        return w;
    }

    /** Draws a width-bounded pill tag that never overflows maxWidth, with optional hover highlight. */
    public static int drawBadgeClipped(
        GuiGraphics g, String text, int x, int y, int maxWidth, int bgColor, int fgColor, boolean hovered
    ) {
        if (maxWidth < 24) return 0;
        Font font = Minecraft.getInstance().font;
        int availTextW = Math.max(8, maxWidth - 12);
        String shown = font.width(text) <= availTextW
            ? text
            : font.plainSubstrByWidth(text, Math.max(6, availTextW - font.width("…"))) + "…";
        int w = Math.min(maxWidth, font.width(shown) + 10);
        g.fill(x, y, x + w, y + 13, hovered ? 0xAA233B56 : bgColor);
        g.fill(x, y, x + 2, y + 13, fgColor);
        if (hovered) {
            g.fill(x, y, x + w, y + 1, 0x887CCBFF);
            g.fill(x, y + 12, x + w, y + 13, 0x664EA8DE);
        }
        g.drawString(font, shown, x + 5, y + 3, fgColor, false);
        return w;
    }

    /** Draws a smooth animated activity pulse along a horizontal bar while the agent is working. */
    public static void drawActivityBar(GuiGraphics g, int left, int y, int right, boolean active, int accent) {
        g.fill(left, y, right, y + 1, 0x384E7396);
        if (!active) return;
        int span = Math.max(24, (right - left) / 4);
        int travel = Math.max(1, (right - left) - span);
        double phase = (System.currentTimeMillis() % 1600L) / 1600.0;
        double pos = phase < 0.5 ? phase * 2.0 : (1.0 - phase) * 2.0;
        int segStart = left + (int) Math.round(pos * travel);
        g.fill(segStart, y, Math.min(right, segStart + span), y + 2, accent);
    }

    private static void px(GuiGraphics g, int ox, int oy, int scale, int x1, int y1, int x2, int y2, int color) {
        g.fill(ox + x1 * scale, oy + y1 * scale, ox + (x2 + 1) * scale, oy + (y2 + 1) * scale, color);
    }

    /**
     * Renders the signature 16x16 pixel-art AIBotAssist Brand Robot Mascot at (x, y) with size (16 * scale).
     */
    public static void drawBrandLogo(GuiGraphics g, int x, int y, int scale, BrandState state) {
        int s = Math.max(1, scale);
        long now = System.currentTimeMillis();
        boolean working = state == BrandState.WORKING;
        boolean failed = state == BrandState.FAILED;
        boolean offline = state == BrandState.OFFLINE;

        int eyeMain = failed ? ACCENT_AMBER
            : working ? 0xFF7AD8FF
            : offline ? 0xFF6B829C
            : ACCENT_GREEN;
        int eyeShade = failed ? 0xFFD98A3C
            : working ? 0xFF42A5E0
            : offline ? 0xFF536982
            : 0xFF38B696;
        int eyeGlint = failed ? 0xFFFFF0D6
            : offline ? 0xFF9EB4CC
            : 0xFFEAFFF8;
        int earGlow = failed ? ACCENT_AMBER : offline ? 0xFF58708A : ACCENT_BLUE;
        int collarCore = failed ? ACCENT_AMBER : offline ? 0xFF58708A : ACCENT_BLUE;

        // 1. Signal antenna diamond aura & orb
        boolean pulseBright = working && ((now / 260L) % 2L == 0L);
        int auraAlpha = working ? (pulseBright ? 0x78 : 0x38) : (offline ? 0x18 : 0x46);
        int auraRgb = (eyeMain & 0x00FFFFFF) | (auraAlpha << 24);
        px(g, x, y, s, 7, 0, 8, 0, auraRgb);
        px(g, x, y, s, 6, 1, 6, 1, auraRgb);
        px(g, x, y, s, 9, 1, 9, 1, auraRgb);
        px(g, x, y, s, 7, 1, 7, 1, pulseBright ? 0xFFFFFFFF : eyeGlint);
        px(g, x, y, s, 8, 1, 8, 1, eyeMain);
        px(g, x, y, s, 7, 2, 8, 2, eyeShade);
        px(g, x, y, s, 7, 3, 8, 3, 0xFF6B87A6);

        // 2. Brushed metallic helmet chassis (3D beveled shading)
        int shellTopL = offline ? 0xFFC2D2E3 : 0xFFE3F0FC;
        int shellTopR = offline ? 0xFFAABFD4 : 0xFFC8DDF2;
        int shellMain = offline ? 0xFF8399B2 : 0xFF99B5D2;
        int shellBrow = offline ? 0xFF9AB0C8 : 0xFFB5CCE4;
        int shellEdgeL = offline ? 0xFFB2C6DC : 0xFFCEE2F6;
        int shellEdgeR = offline ? 0xFF5D748E : 0xFF6E8AA8;
        int shellChin = offline ? 0xFF4B617A : 0xFF5A7593;

        px(g, x, y, s, 4, 4, 8, 4, shellTopL);
        px(g, x, y, s, 9, 4, 11, 4, shellTopR);
        px(g, x, y, s, 3, 5, 12, 12, shellMain);
        px(g, x, y, s, 4, 5, 11, 5, shellBrow);
        px(g, x, y, s, 3, 5, 3, 11, shellEdgeL);
        px(g, x, y, s, 12, 5, 12, 12, shellEdgeR);
        px(g, x, y, s, 4, 12, 11, 12, offline ? 0xFF6D85A0 : 0xFF7E9AB8);
        px(g, x, y, s, 4, 13, 11, 13, shellChin);

        // 3. Neck dock & core
        px(g, x, y, s, 5, 14, 10, 14, 0xFF38506B);
        px(g, x, y, s, 7, 14, 8, 14, collarCore);

        // 4. Side headphone pods
        px(g, x, y, s, 2, 6, 2, 10, offline ? 0xFF33577A : 0xFF3970A0);
        px(g, x, y, s, 1, 7, 1, 9, earGlow);
        px(g, x, y, s, 13, 6, 13, 10, offline ? 0xFF2A4968 : 0xFF2F5E88);
        px(g, x, y, s, 14, 7, 14, 9, earGlow);

        // 5. Dark obsidian visor
        px(g, x, y, s, 4, 6, 11, 11, 0xFF0A121D);
        px(g, x, y, s, 5, 6, 10, 6, 0xFF15273C);

        // 6. Expressive eyes + voice/status LED bar (with 1px visor gap on row 9)
        boolean naturalBlink = !offline && !failed && (now % 4400L) > 4260L;
        if (offline) {
            // Calm standby horizontal half-lid eyes
            px(g, x, y, s, 5, 8, 6, 8, eyeMain);
            px(g, x, y, s, 9, 8, 10, 8, eyeMain);
            px(g, x, y, s, 7, 10, 8, 10, 0xFF3E556E);
        } else if (naturalBlink) {
            px(g, x, y, s, 5, 8, 6, 8, eyeMain);
            px(g, x, y, s, 9, 8, 10, 8, eyeMain);
            px(g, x, y, s, 7, 10, 8, 10, 0xFF5CC2F2);
        } else {
            px(g, x, y, s, 5, 7, 6, 8, eyeMain);
            px(g, x, y, s, 5, 7, 5, 7, eyeGlint);
            px(g, x, y, s, 6, 8, 6, 8, eyeShade);

            px(g, x, y, s, 9, 7, 10, 8, eyeMain);
            px(g, x, y, s, 9, 7, 9, 7, eyeGlint);
            px(g, x, y, s, 10, 8, 10, 8, eyeShade);

            if (working) {
                int step = (int) ((now / 180L) % 4L);
                int waveX = 6 + (step == 3 ? 1 : step);
                px(g, x, y, s, 6, 10, 9, 10, 0xFF24587A);
                px(g, x, y, s, waveX, 10, Math.min(9, waveX + 1), 10, 0xFF8BE9FD);
            } else if (failed) {
                px(g, x, y, s, 6, 10, 9, 10, ACCENT_AMBER);
            } else {
                px(g, x, y, s, 7, 10, 8, 10, 0xFF5CC2F2);
            }
        }
    }

    /**
     * Renders the chamfered 20x20 Brand Emblem Badge (total size = 20 * scale) containing the 16x16 Brand Robot.
     */
    public static void drawBrandBadge(GuiGraphics g, int x, int y, int scale, BrandState state, int bgAlpha) {
        int s = Math.max(1, scale);
        int size = 20 * s;
        int clampedAlpha = Math.max(0, Math.min(255, bgAlpha));
        int bgTop = (clampedAlpha << 24) | 0x132234;
        int bgMid = (clampedAlpha << 24) | 0x0E1A28;
        int bgBot = (clampedAlpha << 24) | 0x0A131E;

        // Chamfered dark-slate interior
        g.fill(x + s, y + s, x + size - s, y + 7 * s, bgTop);
        g.fill(x + s, y + 7 * s, x + size - s, y + 14 * s, bgMid);
        g.fill(x + s, y + 14 * s, x + size - s, y + size - s, bgBot);

        int topAccent = switch (state) {
            case FAILED -> ACCENT_AMBER;
            case WORKING -> 0xFF7CCBFF;
            case READY -> ACCENT_GREEN;
            case EMBLEM -> ACCENT_BLUE;
            case OFFLINE -> 0xFF5A718A;
        };
        int borderAlpha = state == BrandState.WORKING ? 0xD8 : Math.max(0x68, clampedAlpha);
        int sideBorder = (borderAlpha << 24) | 0x315275;
        int bottomBorder = (borderAlpha << 24) | 0x243B55;
        int cornerPixel = (borderAlpha << 24) | 0x3B6894;

        // Chamfered border lines
        g.fill(x + 2 * s, y, x + size - 2 * s, y + s, topAccent);
        g.fill(x + 2 * s, y + size - s, x + size - 2 * s, y + size, bottomBorder);
        g.fill(x, y + 2 * s, x + s, y + size - 2 * s, sideBorder);
        g.fill(x + size - s, y + 2 * s, x + size, y + size - 2 * s, sideBorder);

        // Corner bevel pixels
        g.fill(x + s, y + s, x + 2 * s, y + 2 * s, cornerPixel);
        g.fill(x + size - 2 * s, y + s, x + size - s, y + 2 * s, cornerPixel);
        g.fill(x + s, y + size - 2 * s, x + 2 * s, y + size - s, cornerPixel);
        g.fill(x + size - 2 * s, y + size - 2 * s, x + size - s, y + size - s, cornerPixel);

        drawBrandLogo(g, x + 2 * s, y + 2 * s, s, state);
    }

    public static void renderHud(GuiGraphics graphics) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui || !ClientMod.settings.hudEnabled || !ClientMod.survivalShortcut || mc.screen != null) return;
        int left = 5, top = graphics.guiHeight() - 25;
        if (top < 0) return;
        int alpha = Math.max(60, Math.min(245, (int) Math.round(ClientMod.settings.hudOpacity * 255)));
        if (ClientMod.survivalDenial.isEmpty()) drawBrandBadge(graphics, left, top, 1, currentBrandState(), alpha);
        else graphics.drawString(mc.font, ClientMod.survivalDenial, left, top, TEXT_MUTED);
    }

    public static void drawClipped(GuiGraphics graphics, Component text, int x, int y, int width, int color) {
        var font = Minecraft.getInstance().font;
        graphics.drawString(font, font.plainSubstrByWidth(text.getString(), Math.max(1, width)), x, y, color);
    }

    /** Sleek dark-glass onboarding choice card (left: TokenNest, right: Custom API). */
    public static final class OnboardingCardButton extends AbstractButton {
        private final String badge;
        private final Component subtitle;
        private final int accentColor;
        private final Runnable onPressAction;

        public OnboardingCardButton(
            int x, int y, int width, int height,
            String badge, Component title, Component subtitle,
            int accentColor, Runnable onPressAction
        ) {
            super(x, y, width, height, title);
            this.badge = badge;
            this.subtitle = subtitle;
            this.accentColor = accentColor;
            this.onPressAction = onPressAction;
        }

        @Override
        public void onPress() {
            if (active && visible && onPressAction != null) onPressAction.run();
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            Font font = Minecraft.getInstance().font;
            boolean hot = isHoveredOrFocused() && active;
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();

            int bg = hot ? 0xEE182B42 : 0xDC101D2D;
            int border = hot ? accentColor : 0x77365577;
            g.fill(x, y, x + w, y + h, bg);
            g.fill(x, y, x + w, y + 2, accentColor);
            g.fill(x, y + h - 1, x + w, y + h, border);
            g.fill(x, y + 2, x + 1, y + h - 1, border);
            g.fill(x + w - 1, y + 2, x + w, y + h - 1, border);

            boolean compact = h < 50;
            if (!compact) {
                int pillBg = (accentColor & 0x00FFFFFF) | 0x26000000;
                int bw = font.width(badge) + 8;
                g.fill(x + 9, y + 7, x + 9 + bw, y + 18, pillBg);
                g.drawString(font, badge, x + 13, y + 9, accentColor, false);
            }

            int titleY = compact ? (y + 7) : (y + 22);
            int subY = compact ? (y + 20) : (y + 35);
            String arrow = hot ? " →" : "";
            int arrowW = font.width(arrow);
            Component boldTitle = getMessage().copy().withStyle(ChatFormatting.BOLD);
            drawClipped(g, boldTitle, x + 9, titleY, Math.max(24, w - 18 - arrowW), hot ? 0xFFFFFFFF : TEXT_PRIMARY);
            if (hot) {
                g.drawString(font, arrow, x + w - 9 - arrowW, titleY, accentColor, false);
            }
            if (subY + 9 <= y + h - 2) {
                drawClipped(g, subtitle, x + 9, subY, Math.max(24, w - 18), hot ? 0xFFC8DCF2 : TEXT_MUTED);
            }
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    /** Sleek dark-glass quick-prompt chip button for the configured empty chat state. */
    public static final class QuickChipButton extends AbstractButton {
        private final int accentColor;
        private final Runnable onPressAction;

        public QuickChipButton(int x, int y, int width, int height, Component message, int accentColor, Runnable onPressAction) {
            super(x, y, width, height, message);
            this.accentColor = accentColor;
            this.onPressAction = onPressAction;
        }

        @Override
        public void onPress() {
            if (active && visible && onPressAction != null) onPressAction.run();
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            Font font = Minecraft.getInstance().font;
            boolean hot = isHoveredOrFocused() && active;
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            int bg = !active ? 0x700D1520 : (hot ? 0xE6192E47 : 0xCC111E2E);
            int border = hot ? 0xAA5BAEE5 : 0x55355270;
            g.fill(x, y, x + w, y + h, bg);
            g.fill(x, y, x + 2, y + h, active ? accentColor : 0xFF495B70);
            g.fill(x + 2, y, x + w, y + 1, border);
            g.fill(x + 2, y + h - 1, x + w, y + h, border);
            g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);

            int textColor = !active ? 0xFF6B7D92 : (hot ? 0xFFFFFFFF : 0xFFDCEAFB);
            drawClipped(g, getMessage(), x + 8, y + (h - 8) / 2, Math.max(20, w - 14), textColor);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    /** Sleek cyber-obsidian button with neon top accent strip, corner brackets, and hover glow. */
    public static final class CyberButton extends AbstractButton {
        private final int accentColor;
        private boolean selectedTab;
        private final java.util.function.Consumer<CyberButton> onPressAction;

        public CyberButton(int x, int y, int width, int height, Component message, int accentColor, Runnable action) {
            this(x, y, width, height, message, accentColor, b -> action.run());
        }

        public CyberButton(int x, int y, int width, int height, Component message, int accentColor,
                           java.util.function.Consumer<CyberButton> onPressAction) {
            super(x, y, width, height, message);
            this.accentColor = accentColor;
            this.onPressAction = onPressAction;
        }

        public void setSelectedTab(boolean selected) {
            selectedTab = selected;
            active = !selected;
        }

        @Override
        public void onPress() {
            if (active && visible && onPressAction != null) onPressAction.accept(this);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            Font font = Minecraft.getInstance().font;
            boolean hot = isHoveredOrFocused() && active;
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();

            int bg = !active ? 0x990A111A : (hot ? 0xF21B324C : 0xE6101D2D);
            int topBar = !active ? 0x663B4F66 : (hot ? 0xFFFFFFFF : accentColor);
            int border = !active ? 0x44293B50 : (hot ? accentColor : 0x88355678);

            if (selectedTab) {
                bg = 0xFF203447;
                topBar = accentColor;
                border = accentColor;
            }
            g.fill(x, y, x + w, y + h, bg);
            // Neon top accent bar & subtle inner glow on hover
            g.fill(x, y, x + w, y + 1, topBar);
            if (hot) {
                int glow = (accentColor & 0x00FFFFFF) | 0x2A000000;
                g.fill(x + 1, y + 1, x + w - 1, y + 4, glow);
            }
            // Crisp bottom & side borders
            g.fill(x, y + h - 1, x + w, y + h, border);
            g.fill(x, y + 1, x + 1, y + h - 1, border);
            g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);

            // Corner tactical ticks
            int tickCol = !active ? 0x55475E78 : accentColor;
            g.fill(x, y + h - 2, x + 2, y + h, tickCol);
            g.fill(x + w - 2, y + h - 2, x + w, y + h, tickCol);

            int textCol = selectedTab ? 0xFFFFFFFF : !active ? 0xFF5D7187 : (hot ? 0xFFFFFFFF : 0xFFE6F2FF);
            String raw = getMessage().getString();
            String clipped = font.plainSubstrByWidth(raw, Math.max(8, w - 6));
            int tw = font.width(clipped);
            g.drawString(font, clipped, x + (w - tw) / 2, y + (h - 8) / 2, textCol, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}

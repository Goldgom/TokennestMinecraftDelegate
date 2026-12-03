package top.goldgom.aibotassist.client;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import top.goldgom.aibotassist.AIBotAssist;

/** Quick model switcher: sources (providers) on the left, the active source's models grouped by vendor on the right. */
public final class ModelSwitcherScreen extends Screen implements ImeManagedScreen {
    private static final Map<String, List<String>> CACHE = new HashMap<>();
    private static final int SOURCE_ROW = 26;
    private static final int LIST_ROW = 13;

    private record Entry(String family, String id, int count) {
        boolean header() { return id == null; }
    }

    private record Hit(int x, int y, int w, int h, Runnable action) {
        boolean contains(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private final Screen parent;
    private final InputMethodOverlay ime = new InputMethodOverlay();
    private final List<Hit> hits = new ArrayList<>();
    private EditBox search;
    private AbstractButton authButton;
    private String query = "";
    private String familyFilter = "";
    private List<String> models = List.of();
    private List<Entry> entries = List.of();
    private LinkedHashMap<String, List<String>> groups = new LinkedHashMap<>();
    private List<ClientSettings.ProviderProfile> providers = List.of();
    private final Map<String, AiConnection.SavedAuthKind> auth = new HashMap<>();
    private boolean loading;
    private String loadedFor = "";
    private String error = "";
    private int requestGen;
    private int listScroll, sourceScroll;
    private int px0, py0, px1, py1, srcLeft, srcRight, srcTop, listLeft, listRight, chipsTop, listTop, listBottom;

    public ModelSwitcherScreen(Screen parent) {
        super(AgentUi.tr("switcher.title"));
        this.parent = parent;
    }

    private static boolean shared() { return ClientServerApi.shared(); }

    private static String activeId() { return ClientMod.settings.activeProvider().id; }

    @Override
    protected void init() {
        ime.clearRegistrations();
        int pw = Math.min(660, width - 16);
        int ph = Math.min(400, height - 16);
        px0 = (width - pw) / 2;
        py0 = (height - ph) / 2;
        px1 = px0 + pw;
        py1 = py0 + ph;
        int srcW = Math.clamp(pw / 4, 104, 170);
        srcLeft = px0 + 8;
        srcRight = srcLeft + srcW;
        srcTop = py0 + 44;
        listLeft = srcRight + 8;
        listRight = px1 - 8;
        chipsTop = py0 + 56;
        listBottom = py1 - 20;

        int cursor = px1 - 8 - 18;
        addRenderableWidget(new AgentUi.CyberButton(cursor, py0 + 8, 18, 18, Component.literal("×"), 0xFFF26D6D, this::onClose));
        cursor -= 4 + 64;
        addRenderableWidget(new AgentUi.CyberButton(cursor, py0 + 8, 64, 18, AgentUi.tr("switcher.manage"), 0xFF56CFF5, () -> {
            minecraft.setScreen(new ConnectionConfigScreen(this));
        }));
        cursor -= 4 + 42;
        var refresh = addRenderableWidget(new AgentUi.CyberButton(cursor, py0 + 8, 42, 18, AgentUi.tr("switcher.refresh"), 0xFF4BE898, () -> reload(true)));
        refresh.active = !shared();

        int pillW = 26;
        ime.setModePillBounds(listLeft, py0 + 34, pillW, 18);
        search = new EditBox(font, listLeft + pillW + 3, py0 + 34, listRight - listLeft - pillW - 3, 18, AgentUi.tr("switcher.search"));
        search.setMaxLength(80);
        search.setValue(query);
        search.setHint(AgentUi.tr("switcher.search"));
        search.setResponder(value -> {
            if (!value.equals(query)) {
                query = value;
                listScroll = 0;
                rebuildEntries();
            }
        });
        ime.register(search, true);
        addRenderableWidget(search);
        setInitialFocus(search);

        int authW = 120;
        authButton = addRenderableWidget(new AgentUi.CyberButton((listLeft + listRight - authW) / 2, (chipsTop + listBottom) / 2 + 8,
            authW, 18, AgentUi.tr("switcher.sign_in"), AgentUi.ACCENT_GREEN, this::openAuth));

        refreshProviders();
        if (!activeId().equals(loadedFor) || (models.isEmpty() && !loading)) reload(false);
        else rebuildEntries();
        syncAuthButton();
    }

    private void refreshProviders() {
        ClientMod.settings.ensureProvidersInitialized();
        providers = List.copyOf(ClientMod.settings.providers);
        auth.clear();
        String user = ClientMod.currentUserIdentity();
        for (var p : providers) auth.put(p.id, ClientMod.connection.inspectSavedAuth(user, p));
    }

    private void syncAuthButton() {
        if (authButton != null) authButton.visible = !shared() && !loading && !AgentUi.isConnectionConfigured();
    }

    private void openAuth() {
        var p = ClientMod.settings.activeProvider();
        if (p.isTokenNest()) minecraft.setScreen(new TokenNestConnectScreen(this));
        else if (p.isOpenCodeFree()) minecraft.setScreen(new ConnectionConfigScreen(this));
        else minecraft.setScreen(new CustomApiConnectScreen(this, p.id));
    }

    private void reload(boolean force) {
        String pid = activeId();
        loadedFor = pid;
        error = "";
        int gen = ++requestGen;
        if (!AgentUi.isConnectionConfigured()) {
            loading = false;
            models = List.of();
            rebuildEntries();
            syncAuthButton();
            return;
        }
        List<String> cached = CACHE.get(pid);
        if (cached != null && !force) {
            models = cached;
            rebuildEntries();
        } else if (cached == null) {
            models = List.of();
            rebuildEntries();
        }
        loading = true;
        syncAuthButton();
        ClientMod.loadModels(list -> {
            if (gen != requestGen) return;
            loading = false;
            models = List.copyOf(list);
            if (!shared()) CACHE.put(pid, models);
            rebuildEntries();
            syncAuthButton();
        }, err -> {
            if (gen != requestGen) return;
            loading = false;
            error = err;
            syncAuthButton();
        });
    }

    private void rebuildEntries() {
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<String> filtered = q.isEmpty() ? models
            : models.stream().filter(id -> id.toLowerCase(Locale.ROOT).contains(q)
                || familyLabel(ModelFamilies.family(id)).toLowerCase(Locale.ROOT).contains(q)).toList();
        groups = ModelFamilies.group(filtered);
        if (!familyFilter.isEmpty() && !groups.containsKey(familyFilter)) familyFilter = "";
        List<Entry> out = new ArrayList<>();
        for (var group : groups.entrySet()) {
            if (!familyFilter.isEmpty() && !group.getKey().equals(familyFilter)) continue;
            out.add(new Entry(group.getKey(), null, group.getValue().size()));
            for (String id : group.getValue()) out.add(new Entry(group.getKey(), id, 0));
        }
        entries = out;
        listScroll = Math.max(0, Math.min(listScroll, maxListScroll()));
    }

    private static String familyLabel(String key) {
        String label = ModelFamilies.label(key);
        return label != null ? label : AgentUi.tr("switcher.family_other").getString();
    }

    private int maxListScroll() {
        return Math.max(0, entries.size() * LIST_ROW - Math.max(LIST_ROW, listBottom - listTop - 4));
    }

    // ---- actions ----

    private void selectProvider(ClientSettings.ProviderProfile p) {
        if (shared() || p.id.equals(activeId())) return;
        if (ClientMod.isBusy()) {
            error = AgentUi.tr("switcher.busy").getString();
            return;
        }
        if (!ClientMod.switchToProvider(p.id)) {
            error = AgentUi.tr("switcher.save_failed").getString();
            return;
        }
        familyFilter = "";
        listScroll = 0;
        refreshProviders();
        reload(false);
    }

    private void choose(String id) {
        if (shared()) {
            onClose();
            return;
        }
        if (ClientMod.isBusy()) {
            error = AgentUi.tr("switcher.busy").getString();
            return;
        }
        if (!id.equals(ClientMod.settings.model)) {
            ClientSettings next = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
            next.model = id;
            next.syncTopLevelToActiveProvider();
            try {
                next.save();
                ClientMod.settings = next;
            } catch (Exception e) {
                error = AgentUi.tr("switcher.save_failed").getString();
                return;
            }
        }
        onClose();
    }

    // ---- rendering ----

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.renderBackground(g, mouseX, mouseY, delta);
        AgentUi.drawPanel(g, px0, py0, px1, py1);
        g.fill(srcLeft, srcTop - 12, srcRight, py1 - 8, AgentUi.PANEL_INNER);
        g.fill(listLeft, chipsTop - 2, listRight, listBottom, AgentUi.PANEL_INNER);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        hits.clear();
        boolean overlay = ime.overlapsOverlay(mouseX, mouseY);
        int mx = overlay ? -1 : mouseX, my = overlay ? -1 : mouseY;

        g.drawString(font, title.copy().withStyle(ChatFormatting.BOLD), px0 + 12, py0 + 13, AgentUi.TEXT_PRIMARY, false);
        g.drawString(font, AgentUi.tr("switcher.sources"), srcLeft + 5, srcTop - 9, AgentUi.TEXT_MUTED, false);

        renderSources(g, mx, my);
        renderChips(g, mx, my);
        renderModelList(g, mx, my);

        String current = AgentUi.tr("switcher.current", AgentUi.connectionBadgeText()).getString();
        int footerY = py1 - 14;
        if (!error.isBlank()) {
            AgentUi.drawClipped(g, Component.literal(error), listLeft, footerY, listRight - listLeft, AgentUi.ACCENT_AMBER);
        } else {
            String hint = AgentUi.tr("switcher.hint").getString();
            int hintW = font.width(hint);
            boolean showHint = listRight - listLeft > font.width(current) + hintW + 16;
            AgentUi.drawClipped(g, Component.literal(current), listLeft, footerY, listRight - listLeft - (showHint ? hintW + 8 : 0), 0xFF93A5BB);
            if (showHint) g.drawString(font, hint, listRight - hintW, footerY, 0xFF6F849C, false);
        }
        ime.render(g, font, width, height, mouseX, mouseY, getFocused());
    }

    private void renderSources(GuiGraphics g, int mx, int my) {
        int bottom = py1 - 10;
        int visible = Math.max(1, (bottom - srcTop) / SOURCE_ROW);
        sourceScroll = Math.max(0, Math.min(sourceScroll, Math.max(0, providers.size() - visible)));
        String active = shared() ? "" : activeId();
        int textW = srcRight - srcLeft - 14;
        for (int i = 0; i < visible && sourceScroll + i < providers.size(); i++) {
            var p = providers.get(sourceScroll + i);
            int y = srcTop + i * SOURCE_ROW;
            boolean isActive = p.id.equals(active);
            boolean hover = !shared() && mx >= srcLeft && mx < srcRight && my >= y && my < y + SOURCE_ROW - 2;
            var kind = auth.getOrDefault(p.id, AiConnection.SavedAuthKind.NONE);
            boolean usable = p.isOpenCodeFree() || kind != AiConnection.SavedAuthKind.NONE;
            g.fill(srcLeft + 2, y, srcRight - 2, y + SOURCE_ROW - 2, isActive ? 0xC814273D : hover ? 0x8A15253A : 0x500D1826);
            g.fill(srcLeft + 2, y, srcLeft + 4, y + SOURCE_ROW - 2,
                isActive ? AgentUi.ACCENT_GREEN : usable ? AgentUi.ACCENT_BLUE : 0xFF4D6178);
            int nameColor = isActive ? AgentUi.TEXT_PRIMARY : usable ? 0xFFD3E2F2 : 0xFF8A9BB0;
            g.drawString(font, font.plainSubstrByWidth(p.label, textW), srcLeft + 8, y + 3, nameColor, false);
            String sub = p.isOpenCodeFree() ? AgentUi.tr("switcher.auth_free").getString()
                : switch (kind) {
                    case OAUTH -> AgentUi.tr("switcher.auth_oauth").getString();
                    case API_KEY -> AgentUi.tr("switcher.auth_key").getString();
                    case NONE -> AgentUi.tr("switcher.auth_none").getString();
                };
            if (isActive && !p.model.isBlank()) sub = p.model;
            g.drawString(font, font.plainSubstrByWidth(sub, textW), srcLeft + 8, y + 13,
                usable ? 0xFF7F95AE : 0xFFB38A5C, false);
            if (!shared()) hits.add(new Hit(srcLeft, y, srcRight - srcLeft, SOURCE_ROW - 2, () -> selectProvider(p)));
        }
        if (providers.size() > visible) {
            int track = bottom - srcTop;
            int thumb = Math.max(10, track * visible / providers.size());
            int max = Math.max(1, providers.size() - visible);
            int ty = srcTop + (track - thumb) * sourceScroll / max;
            g.fill(srcRight - 3, ty, srcRight - 1, ty + thumb, 0xB87AB8E2);
        }
    }

    private void renderChips(GuiGraphics g, int mx, int my) {
        int x = listLeft + 4, y = chipsTop + 2;
        int total = groups.values().stream().mapToInt(List::size).sum();
        List<Map.Entry<String, String>> chips = new ArrayList<>();
        chips.add(Map.entry("", AgentUi.tr("switcher.all", total).getString()));
        for (var group : groups.entrySet()) {
            chips.add(Map.entry(group.getKey(), familyLabel(group.getKey()) + " " + group.getValue().size()));
        }
        int rows = 1;
        if (!models.isEmpty()) {
            for (var chip : chips) {
                int w = font.width(chip.getValue()) + 10;
                if (x + w > listRight - 4 && x > listLeft + 4) {
                    if (rows == 3) break;
                    rows++;
                    x = listLeft + 4;
                    y += 15;
                }
                boolean selected = chip.getKey().equals(familyFilter);
                boolean hover = mx >= x && mx < x + w && my >= y && my < y + 13;
                g.fill(x, y, x + w, y + 13, selected ? 0xE0254A6E : hover ? 0xB01B324C : 0x90132235);
                if (selected) g.fill(x, y + 12, x + w, y + 13, AgentUi.ACCENT_BLUE);
                g.drawString(font, chip.getValue(), x + 5, y + 3, selected ? 0xFFFFFFFF : 0xFFBFD3E8, false);
                String key = chip.getKey();
                hits.add(new Hit(x, y, w, 13, () -> {
                    familyFilter = key.equals(familyFilter) ? "" : key;
                    listScroll = 0;
                    rebuildEntries();
                }));
                x += w + 4;
            }
        }
        listTop = models.isEmpty() ? chipsTop : y + 17;
        g.fill(listLeft + 4, listTop - 2, listRight - 4, listTop - 1, 0x384E7396);
    }

    private void renderModelList(GuiGraphics g, int mx, int my) {
        int top = listTop, bottom = listBottom - 2;
        int center = (listLeft + listRight) / 2;
        if (shared() && models.isEmpty() && !loading) {
            g.drawCenteredString(font, AgentUi.tr("switcher.shared"), center, (top + bottom) / 2, AgentUi.TEXT_MUTED);
            return;
        }
        if (!AgentUi.isConnectionConfigured() && !shared()) {
            g.drawCenteredString(font, AgentUi.tr("switcher.need_auth"), center, (top + bottom) / 2 - 8, AgentUi.ACCENT_AMBER);
            return;
        }
        if (entries.isEmpty()) {
            Component msg = loading ? AgentUi.tr("switcher.loading") : AgentUi.tr("switcher.empty");
            if (!loading && models.isEmpty() && !error.isBlank()) msg = AgentUi.tr("switcher.load_failed");
            g.drawCenteredString(font, msg, center, (top + bottom) / 2 - 4, AgentUi.TEXT_MUTED);
            return;
        }
        listScroll = Math.max(0, Math.min(listScroll, maxListScroll()));
        String current = shared() ? ClientServerApi.policy().model() : ClientMod.settings.model;
        int rowLeft = listLeft + 4, rowRight = listRight - 8;
        g.enableScissor(listLeft, top, listRight, bottom);
        int first = listScroll / LIST_ROW;
        for (int i = first; i < entries.size(); i++) {
            int y = top + 2 + i * LIST_ROW - listScroll;
            if (y > bottom) break;
            Entry e = entries.get(i);
            if (e.header()) {
                String label = familyLabel(e.family()) + "  ·  " + e.count();
                g.drawString(font, label, rowLeft + 2, y + 3, 0xFF7FC8F0, false);
                int lx = rowLeft + 8 + font.width(label);
                if (lx < rowRight) g.fill(lx, y + 7, rowRight, y + 8, 0x304E7396);
                continue;
            }
            boolean isCurrent = e.id().equals(current);
            boolean hover = my >= Math.max(y, top) && my < Math.min(y + LIST_ROW, bottom) && mx >= rowLeft && mx < rowRight;
            if (isCurrent || hover) {
                g.fill(rowLeft, y, rowRight, y + LIST_ROW - 1, isCurrent ? 0xA0173B2C : 0x8A1B324C);
            }
            if (isCurrent) g.fill(rowLeft, y, rowLeft + 2, y + LIST_ROW - 1, AgentUi.ACCENT_GREEN);
            String tag = shared() ? "" : ClientMod.connection.modelType(ClientMod.settings, e.id());
            tag = "responses".equals(tag) ? "responses" : "";
            int tagW = tag.isEmpty() ? 0 : font.width(tag) + 8;
            String id = font.plainSubstrByWidth(e.id(), Math.max(10, rowRight - rowLeft - 22 - tagW));
            g.drawString(font, (isCurrent ? "✓ " : "   ") + id, rowLeft + 6, y + 3,
                isCurrent ? 0xFF8FF0C0 : hover ? 0xFFFFFFFF : 0xFFD3E2F2, false);
            if (!tag.isEmpty()) g.drawString(font, tag, rowRight - tagW + 4, y + 3, 0xFF6F849C, false);
            int hy = Math.max(y, top), hh = Math.min(y + LIST_ROW, bottom) - hy;
            if (hh > 0) hits.add(new Hit(rowLeft, hy, rowRight - rowLeft, hh, () -> choose(e.id())));
        }
        g.disableScissor();
        if (loading) {
            String txt = AgentUi.tr("switcher.loading").getString();
            g.drawString(font, txt, listRight - 8 - font.width(txt), chipsTop - 12, 0xFF6F849C, false);
        }
        int max = maxListScroll();
        if (max > 0) {
            int track = bottom - top - 4;
            int viewport = Math.max(LIST_ROW, listBottom - listTop - 4);
            int thumb = Math.max(12, track * viewport / (entries.size() * LIST_ROW));
            int ty = top + 2 + (track - thumb) * listScroll / max;
            g.fill(listRight - 5, top + 2, listRight - 3, bottom - 2, 0x352B4159);
            g.fill(listRight - 5, ty, listRight - 3, ty + thumb, 0xB87AB8E2);
        }
    }

    // ---- input ----

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ime.onMouseClicked(getFocused(), mouseX, mouseY, button, () -> setFocused(search))) return true;
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (button == 0) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit hit = hits.get(i);
                if (hit.contains(mouseX, mouseY)) {
                    hit.action().run();
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (ime.onMouseScrolled(mouseX, mouseY, vertical)) return true;
        if (mouseX >= srcLeft && mouseX < srcRight && mouseY >= srcTop && mouseY < py1) {
            sourceScroll = Math.max(0, sourceScroll - (int) Math.signum(vertical));
            return true;
        }
        if (mouseX >= listLeft && mouseX < listRight && mouseY >= chipsTop && mouseY < listBottom) {
            listScroll = Math.max(0, Math.min(maxListScroll(), listScroll - (int) Math.round(vertical * LIST_ROW * 3)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (ime.onKeyPressed(getFocused(), key, scan, modifiers)) return true;
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            for (Entry e : entries) {
                if (!e.header()) {
                    choose(e.id());
                    return true;
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_PAGE_UP) {
            int page = Math.max(LIST_ROW, listBottom - listTop - LIST_ROW * 2);
            listScroll = Math.max(0, Math.min(maxListScroll(), listScroll + (key == GLFW.GLFW_KEY_PAGE_DOWN ? page : -page)));
            return true;
        }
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
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        requestGen++;
        loading = false;
        ime.onScreenRemoved();
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}

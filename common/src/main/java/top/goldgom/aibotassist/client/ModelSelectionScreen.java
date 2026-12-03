package top.goldgom.aibotassist.client;

import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Searchable, mouse-wheel navigable picker for models and TokenNest groups. */
public final class ModelSelectionScreen extends Screen implements ImeManagedScreen {
    private final Screen parent;
    private final List<String> allItems;
    private List<String> filtered = List.of();
    private final Consumer<String> selected;
    private final boolean typed;
    private final String currentSelection;
    private String query = "";
    private EditBox searchBox;
    private final InputMethodOverlay ime = new InputMethodOverlay();
    private int page;
    private int panelLeft, panelRight, formWidth;

    public ModelSelectionScreen(Screen parent, List<String> models, Consumer<String> selected) {
        this(parent, models, selected, false, ClientMod.settings == null ? "" : ClientMod.settings.group);
    }

    public ModelSelectionScreen(Screen parent, List<String> models, Consumer<String> selected, boolean typed) {
        this(parent, models, selected, typed, ClientMod.settings == null ? "" : ClientMod.settings.model);
    }

    public ModelSelectionScreen(Screen parent, List<String> models, Consumer<String> selected, boolean typed, String currentSelection) {
        super(Component.translatable(typed ? "aibotassist.settings.select_model" : "aibotassist.settings.select_entry"));
        this.parent = parent;
        this.allItems = List.copyOf(models);
        this.selected = selected;
        this.typed = typed;
        this.currentSelection = currentSelection == null ? "" : currentSelection;
        applyFilter();
    }

    private void applyFilter() {
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            filtered = allItems;
        } else {
            filtered = allItems.stream().filter(id -> {
                if (id.toLowerCase(Locale.ROOT).contains(q)) return true;
                if (typed && ClientMod.settings != null) {
                    return ClientMod.connection.modelType(ClientMod.settings, id).toLowerCase(Locale.ROOT).contains(q);
                }
                return false;
            }).toList();
        }
    }

    private int rowsPerPage() {
        return Math.max(1, (height - 118) / 23);
    }

    private int totalPages() {
        int rows = rowsPerPage();
        return Math.max(1, (filtered.size() + rows - 1) / rows);
    }

    @Override
    protected void init() {
        ime.clearRegistrations();
        formWidth = Math.min(460, width - 24);
        int panelWidth = Math.min(500, width - 16);
        panelLeft = (width - panelWidth) / 2;
        panelRight = panelLeft + panelWidth;
        int left = (width - formWidth) / 2;

        int pillW = 26;
        ime.setModePillBounds(left, 30, pillW, 18);
        searchBox = new EditBox(font, left + pillW + 3, 30, formWidth - pillW - 3, 18, Component.translatable("aibotassist.settings.search_hint"));
        searchBox.setMaxLength(80);
        searchBox.setValue(query);
        searchBox.setHint(Component.translatable("aibotassist.settings.search_hint"));
        searchBox.setResponder(next -> {
            if (!Objects.equals(query, next)) {
                query = next;
                page = 0;
                applyFilter();
                rebuildListKeepSearchFocus();
            }
        });
        ime.register(searchBox, false);
        addRenderableWidget(searchBox);
        setInitialFocus(searchBox);

        int rows = rowsPerPage();
        int pages = totalPages();
        page = Math.max(0, Math.min(page, pages - 1));

        for (int row = 0; row < rows && page * rows + row < filtered.size(); row++) {
            String id = filtered.get(page * rows + row);
            boolean active = id.equals(currentSelection);
            String prefix = active ? "✓ " : "";
            String suffix = typed && ClientMod.settings != null
                ? "  [" + ClientMod.connection.modelType(ClientMod.settings, id).toUpperCase(Locale.ROOT) + "]"
                : "";
            Button itemBtn = Button.builder(Component.literal(prefix + id + suffix), b -> selected.accept(id))
                .bounds(left, 54 + row * 23, formWidth, 20).build();
            addRenderableWidget(itemBtn);
        }

        Button previous = Button.builder(Component.literal("<"), b -> {
            page = Math.max(0, page - 1);
            rebuildWidgets();
        }).bounds(left, height - 52, 44, 20).build();
        previous.active = page > 0;
        addRenderableWidget(previous);

        Button next = Button.builder(Component.literal(">"), b -> {
            page = Math.min(totalPages() - 1, page + 1);
            rebuildWidgets();
        }).bounds(left + formWidth - 44, height - 52, 44, 20).build();
        next.active = page + 1 < pages;
        addRenderableWidget(next);

        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(left, height - 28, formWidth, 20).build());
    }

    private void rebuildListKeepSearchFocus() {
        int cursor = searchBox != null ? searchBox.getCursorPosition() : query.length();
        rebuildWidgets();
        if (searchBox != null) {
            setFocused(searchBox);
            searchBox.setCursorPosition(Math.min(cursor, query.length()));
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.renderBackground(graphics, mouseX, mouseY, delta);
        AgentUi.drawPanel(graphics, panelLeft, 6, panelRight, height - 6);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float tickDelta) {
        super.render(graphics, mouseX, mouseY, tickDelta);
        graphics.drawCenteredString(font, title, width / 2, 14, AgentUi.TEXT_PRIMARY);
        if (filtered.isEmpty()) {
            graphics.drawCenteredString(font, Component.translatable("aibotassist.settings.search_empty"), width / 2, 72, AgentUi.TEXT_MUTED);
        }
        String pageSummary = (page + 1) + " / " + totalPages() + "  (" + filtered.size() + ")";
        graphics.drawCenteredString(font, Component.literal(pageSummary), width / 2, height - 46, AgentUi.TEXT_MUTED);
        ime.render(graphics, font, width, height, mouseX, mouseY, getFocused());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ime.onMouseClicked(getFocused(), mouseX, mouseY, button, () -> {
            if (searchBox != null) setFocused(searchBox);
        })) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (ime.onKeyPressed(getFocused(), key, scan, modifiers)) {
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if (ime.onKeyReleased(getFocused(), key, scan, modifiers)) {
            return true;
        }
        return super.keyReleased(key, scan, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (ime.onCharTyped(getFocused(), codePoint, modifiers)) {
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (ime.onMouseScrolled(mouseX, mouseY, vertical)) {
            return true;
        }
        if (totalPages() > 1) {
            int nextPage = Math.max(0, Math.min(totalPages() - 1, page + (vertical < 0 ? 1 : -1)));
            if (nextPage != page) {
                page = nextPage;
                rebuildListKeepSearchFocus();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        ime.onScreenRemoved();
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}

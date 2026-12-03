package top.goldgom.aibotassist.client;

import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Chat composer that behaves like a vanilla single-line box at compact height and becomes a soft-wrapped,
 * scrollable multi-line editor when the player drags it taller. All editing still goes through EditBox,
 * so IME, clipboard, drafts and submission keep their existing behaviour.
 */
final class ComposerBox extends EditBox {
    private static final int PAD = ComposerLayout.PADDING;
    private static final int LINE = ComposerLayout.LINE_HEIGHT;

    private final Font font;
    private int highlight;
    private boolean editable = true;
    private Component hintText;
    private long focusedAt;
    private int scrollLine;
    private int followedCursor = -1, followedLength = -1, followedHeight = -1;
    private String wrappedValue;
    private int wrappedWidth = -1;
    private List<Integer> wrappedStarts = List.of(0);

    ComposerBox(Font font, int x, int y, int width, int height, Component message) {
        super(font, x, y, width, height, message);
        this.font = font;
    }

    boolean isExpanded() {
        return ComposerLayout.expanded(getHeight());
    }

    // ---- state mirrored from private EditBox fields ----

    @Override
    public void setHighlightPos(int pos) {
        super.setHighlightPos(pos);
        highlight = Math.max(0, Math.min(pos, getValue().length()));
    }

    @Override
    public void setEditable(boolean value) {
        super.setEditable(value);
        editable = value;
    }

    @Override
    public void setHint(Component hint) {
        super.setHint(hint);
        hintText = hint;
    }

    @Override
    public void setFocused(boolean focused) {
        if (focused && !isFocused()) focusedAt = Util.getMillis();
        super.setFocused(focused);
    }

    /** Pasted multi-line text keeps its word boundaries instead of being glued together. */
    @Override
    public void insertText(String text) {
        super.insertText(text == null ? "" : text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' '));
    }

    // ---- wrapped geometry ----

    private int textWidth() {
        return Math.max(16, getWidth() - PAD * 2 - 4);
    }

    private List<Integer> starts() {
        String value = getValue();
        int width = textWidth();
        if (!value.equals(wrappedValue) || width != wrappedWidth) {
            wrappedStarts = ComposerLayout.wrap(value, width, font::width);
            wrappedValue = value;
            wrappedWidth = width;
        }
        return wrappedStarts;
    }

    private int visibleLines() {
        return Math.max(1, (getHeight() - PAD * 2) / LINE);
    }

    private int cursor() {
        return Math.max(0, Math.min(getCursorPosition(), getValue().length()));
    }

    private void clampScroll(int lineCount) {
        scrollLine = Math.max(0, Math.min(scrollLine, Math.max(0, lineCount - visibleLines())));
    }

    private void followCursor() {
        int cursor = cursor();
        if (cursor == followedCursor && getValue().length() == followedLength && getHeight() == followedHeight) return;
        followedCursor = cursor;
        followedLength = getValue().length();
        followedHeight = getHeight();
        List<Integer> starts = starts();
        int line = ComposerLayout.lineOf(starts, cursor);
        int visible = visibleLines();
        if (line < scrollLine) scrollLine = line;
        if (line >= scrollLine + visible) scrollLine = line - visible + 1;
        clampScroll(starts.size());
    }

    private int offsetAt(double mouseX, double mouseY) {
        String value = getValue();
        List<Integer> starts = starts();
        int line = scrollLine + (int) Math.floor((mouseY - (getY() + PAD)) / LINE);
        line = Math.max(0, Math.min(starts.size() - 1, line));
        int start = starts.get(line);
        String text = value.substring(start, ComposerLayout.lineEnd(value, starts, line));
        int localX = (int) Math.max(0, Math.round(mouseX - (getX() + PAD)));
        return start + font.plainSubstrByWidth(text, localX).length();
    }

    /** GUI-space caret position used to anchor the built-in and native IME candidate windows. */
    int caretScreenX() {
        if (!isExpanded()) return -1;
        String value = getValue();
        List<Integer> starts = starts();
        int cursor = cursor();
        int line = ComposerLayout.lineOf(starts, cursor);
        return getX() + PAD + font.width(value.substring(starts.get(line), cursor));
    }

    int caretScreenY() {
        if (!isExpanded()) return getY();
        followCursor();
        int line = ComposerLayout.lineOf(starts(), cursor());
        int visibleIndex = Math.max(0, Math.min(visibleLines() - 1, line - scrollLine));
        return getY() + PAD + visibleIndex * LINE - 1;
    }

    // ---- input ----

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (!isExpanded()) {
            super.onClick(mouseX, mouseY);
            return;
        }
        moveCursorTo(offsetAt(mouseX, mouseY), Screen.hasShiftDown());
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double dragX, double dragY) {
        if (isExpanded()) moveCursorTo(offsetAt(mouseX, mouseY), true);
        else super.onDrag(mouseX, mouseY, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!isExpanded() || !isMouseOver(mouseX, mouseY)) return false;
        int lines = starts().size();
        if (lines <= visibleLines()) return false;
        scrollLine -= (int) Math.signum(vertical);
        clampScroll(lines);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (isExpanded() && isActive() && isFocused() && !Screen.hasControlDown()) {
            String value = getValue();
            List<Integer> starts = starts();
            int cursor = cursor();
            int line = ComposerLayout.lineOf(starts, cursor);
            boolean shift = Screen.hasShiftDown();
            switch (key) {
                case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> {
                    int target = line + (key == GLFW.GLFW_KEY_UP ? -1 : 1);
                    if (target < 0) {
                        moveCursorTo(0, shift);
                    } else if (target >= starts.size()) {
                        moveCursorTo(value.length(), shift);
                    } else {
                        int column = font.width(value.substring(starts.get(line), cursor));
                        int start = starts.get(target);
                        String text = value.substring(start, ComposerLayout.lineEnd(value, starts, target));
                        moveCursorTo(start + font.plainSubstrByWidth(text, column).length(), shift);
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_HOME -> {
                    moveCursorTo(starts.get(line), shift);
                    return true;
                }
                case GLFW.GLFW_KEY_END -> {
                    moveCursorTo(ComposerLayout.lineEnd(value, starts, line), shift);
                    return true;
                }
                default -> {
                }
            }
        }
        return super.keyPressed(key, scan, modifiers);
    }

    // ---- rendering ----

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!isExpanded()) {
            super.renderWidget(g, mouseX, mouseY, partialTick);
            return;
        }
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean focused = isFocused();
        g.fill(x, y, x + w, y + h, focused ? 0xFFFFFFFF : 0xFFA0A0A0);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFF000000);

        String value = getValue();
        followCursor();
        List<Integer> starts = starts();
        clampScroll(starts.size());
        int visible = visibleLines();
        int tx = x + PAD, ty = y + PAD;
        int cursor = cursor();
        int selStart = Math.min(cursor, highlight), selEnd = Math.max(cursor, highlight);
        int color = editable ? 0xFFE0E0E0 : 0xFF707070;

        g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
        if (value.isEmpty() && hintText != null && !focused) {
            g.drawString(font, hintText, tx, ty, 0xFF808080);
        }
        int last = Math.min(starts.size(), scrollLine + visible);
        for (int i = scrollLine; i < last; i++) {
            int start = starts.get(i);
            int end = ComposerLayout.lineEnd(value, starts, i);
            int ly = ty + (i - scrollLine) * LINE;
            String text = value.substring(start, end);
            int a = Math.max(selStart, start), b = Math.min(selEnd, end);
            if (a < b) {
                int sx = tx + font.width(value.substring(start, a));
                int ex = tx + font.width(value.substring(start, b));
                g.fill(sx, ly - 1, ex, ly + 9, 0xA03A78C8);
            }
            g.drawString(font, text, tx, ly, color);
        }
        int cursorLine = ComposerLayout.lineOf(starts, cursor);
        boolean blinkOn = (Util.getMillis() - focusedAt) / 300L % 2L == 0L;
        if (focused && editable && blinkOn && cursorLine >= scrollLine && cursorLine < scrollLine + visible) {
            int cx = tx + font.width(value.substring(starts.get(cursorLine), cursor));
            int cy = ty + (cursorLine - scrollLine) * LINE;
            g.fill(cx, cy - 1, cx + 1, cy + 9, 0xFFD0D0D0);
        }
        g.disableScissor();

        if (starts.size() > visible) {
            int trackTop = y + 3, trackBottom = y + h - 3;
            int track = trackBottom - trackTop;
            int thumb = Math.max(6, track * visible / starts.size());
            int maxScroll = Math.max(1, starts.size() - visible);
            int thumbY = trackTop + (track - thumb) * scrollLine / maxScroll;
            g.fill(x + w - 4, trackTop, x + w - 2, trackBottom, 0x40FFFFFF);
            g.fill(x + w - 4, thumbY, x + w - 2, thumbY + thumb, 0xC0A8C8E8);
        }
    }
}

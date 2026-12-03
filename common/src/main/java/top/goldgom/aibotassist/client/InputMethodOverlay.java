package top.goldgom.aibotassist.client;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Per-screen lightweight Chinese IME overlay + native OS IME bridge controller.
 * Ensures typing Chinese never blocks UI buttons, scrolling, shortcuts, or technical ASCII inputs.
 */
public final class InputMethodOverlay {
    public enum Mode {
        BUILTIN("builtin"),
        SYSTEM("system"),
        ENGLISH("en");

        public final String id;

        Mode(String id) {
            this.id = id;
        }

        public static Mode fromId(String raw) {
            if ("system".equalsIgnoreCase(raw)) return SYSTEM;
            if ("en".equalsIgnoreCase(raw)) return ENGLISH;
            return BUILTIN;
        }
    }

    private record FieldSpec(EditBox box, boolean technicalAscii) {}
    private record SegmentPick(String chosenText, String consumedRaw) {}
    private record CandidateHitBox(int x, int y, int w, int h, int pageOffset) {
        boolean contains(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private static final int PAGE_SIZE = 5;
    private static Mode sessionLastChineseMode = Mode.SYSTEM;

    private final List<FieldSpec> fields = new ArrayList<>();
    private static final int MAX_PREEDIT_LENGTH = 256;
    private final StringBuilder rawPinyin = new StringBuilder();
    private final List<SegmentPick> segmentPicks = new ArrayList<>();
    private List<PinyinEngine.Candidate> candidates = List.of();
    private String formattedPreedit = "";
    private int page;
    private int selectedOnPage;
    private boolean openDoubleQuote = true;

    private boolean shiftTapCandidate;
    private long shiftDownAtMs;

    private SystemImeBridge.NativeSnapshot nativeSnapshot = SystemImeBridge.NativeSnapshot.EMPTY;

    // Some system IMEs accept keystrokes before exposing their composition through IMM.
    private boolean awaitingNativeCommit;
    private ModWordIndex.Choices nativeExtras=ModWordIndex.Choices.NONE;
    private EditBox suggestionField;
    private int suggestionCursor;
    private String suggestionValue="";

    // Rendered hit boxes (GUI coordinates)
    private int pillX = -1, pillY = -1, pillW = 0, pillH = 0;
    private int barX, barY, barW, barH;
    private boolean barVisible;
    private int prevBtnX, prevBtnY, prevBtnW, prevBtnH;
    private int nextBtnX, nextBtnY, nextBtnW, nextBtnH;
    private final List<CandidateHitBox> candidateBoxes = new ArrayList<>();

    public void clearRegistrations() {
        awaitingNativeCommit=false;
        fields.clear();
        pillX = -1;
        pillW = 0;
        barVisible = false;
        candidateBoxes.clear();
    }

    public EditBox register(EditBox box, boolean technicalAscii) {
        if (box != null) {
            fields.add(new FieldSpec(box, technicalAscii));
        }
        return box;
    }

    public void setModePillBounds(int x, int y, int w, int h) {
        this.pillX = x;
        this.pillY = y;
        this.pillW = w;
        this.pillH = h;
    }

    public static Mode configuredMode() {
        if (ClientMod.settings == null) return Mode.SYSTEM;
        Mode m = Mode.fromId(ClientMod.settings.imeMode);
        if (m != Mode.ENGLISH) sessionLastChineseMode = m;
        return m;
    }

    public static void setConfiguredMode(Mode next) {
        if (next != Mode.ENGLISH) {
            sessionLastChineseMode = next;
        }
        if (ClientMod.settings != null && !Objects.equals(ClientMod.settings.imeMode, next.id)) {
            ClientMod.settings.imeMode = next.id;
            try {
                ClientMod.settings.save();
            } catch (Exception ignored) {
            }
        }
    }

    public static void cycleConfiguredMode() {
        Mode next = switch (configuredMode()) {
            case BUILTIN -> Mode.SYSTEM;
            case SYSTEM -> Mode.ENGLISH;
            case ENGLISH -> Mode.BUILTIN;
        };
        setConfiguredMode(next);
    }

    private FieldSpec activeField(GuiEventListener focused) {
        for (FieldSpec spec : fields) {
            if ((spec.box() == focused || spec.box().isFocused()) && spec.box().visible && spec.box().isActive()) {
                return spec;
            }
        }
        return null;
    }

    public Mode effectiveMode(GuiEventListener focused) {
        FieldSpec active = activeField(focused);
        if (active == null) return Mode.ENGLISH;
        if (active.technicalAscii()) return Mode.ENGLISH;
        return configuredMode();
    }

    public boolean isBuiltinComposing() {
        return !rawPinyin.isEmpty() || !segmentPicks.isEmpty();
    }

    public boolean isComposing() {
        return isBuiltinComposing() || nativeSnapshot.composing();
    }

    public boolean overlapsOverlay(double mx, double my) {
        return barVisible && mx >= barX && mx <= barX + barW && my >= barY && my <= barY + barH;
    }

    public void clearComposition() {
        rawPinyin.setLength(0);
        segmentPicks.clear();
        candidates = List.of();
        formattedPreedit = "";
        page = 0;
        selectedOnPage = 0;
        barVisible = false;
        candidateBoxes.clear();
    }

    private void refreshCandidates() {
        if (rawPinyin.isEmpty()) {
            if (!segmentPicks.isEmpty()) {
                // All segments resolved -> commit everything!
                commitAllSegmentsToFocused();
            } else {
                clearComposition();
            }
            return;
        }
        PinyinEngine.QueryResult res = PinyinEngine.get().query(rawPinyin.toString());
        this.formattedPreedit = res.formattedPreedit();
        this.candidates = res.candidates();
        this.page = 0;
        this.selectedOnPage = 0;
    }

    private EditBox currentEditableBox() {
        Minecraft mc = Minecraft.getInstance();
        GuiEventListener focused = mc != null && mc.screen != null ? mc.screen.getFocused() : null;
        FieldSpec spec = activeField(focused);
        return spec != null ? spec.box() : null;
    }

    private void commitAllSegmentsToFocused() {
        EditBox box = currentEditableBox();
        StringBuilder sb = new StringBuilder();
        for (SegmentPick p : segmentPicks) sb.append(p.chosenText());
        String finalStr = sb.toString();
        clearComposition();
        if (box != null && !finalStr.isEmpty()) {
            box.insertText(finalStr);
            PinyinEngine.get().recordSelection(finalStr);
        }
    }

    /** Commits the currently highlighted candidate (or raw text if none) into the active EditBox. */
    public void flushActiveCompositionToBox() {
        if (!isBuiltinComposing()) return;
        EditBox box = currentEditableBox();
        if (box == null) {
            clearComposition();
            return;
        }
        StringBuilder out = new StringBuilder();
        for (SegmentPick p : segmentPicks) out.append(p.chosenText());
        if (!candidates.isEmpty()) {
            int idx = Math.min(candidates.size() - 1, page * PAGE_SIZE + selectedOnPage);
            PinyinEngine.Candidate c = candidates.get(Math.max(0, idx));
            out.append(c.text());
            int remStart = Math.min(rawPinyin.length(), c.consumedRawChars());
            if (remStart < rawPinyin.length()) {
                // Also resolve any remaining tail automatically when flushing on external button click
                PinyinEngine.QueryResult tail = PinyinEngine.get().query(rawPinyin.substring(remStart));
                if (!tail.candidates().isEmpty()) {
                    out.append(tail.candidates().getFirst().text());
                } else {
                    out.append(rawPinyin.substring(remStart));
                }
            }
        } else {
            out.append(rawPinyin);
        }
        String text = out.toString();
        clearComposition();
        if (!text.isEmpty()) {
            box.insertText(text);
            PinyinEngine.get().recordSelection(text);
        }
    }

    private void commitRawAscii(EditBox box) {
        StringBuilder out = new StringBuilder();
        for (SegmentPick p : segmentPicks) out.append(p.chosenText());
        out.append(rawPinyin);
        String text = out.toString();
        clearComposition();
        if (box != null && !text.isEmpty()) {
            box.insertText(text);
        }
    }

    private void selectCandidateAtOffset(int offsetOnPage) {
        int absIdx = page * PAGE_SIZE + offsetOnPage;
        if (absIdx < 0 || absIdx >= candidates.size()) return;
        PinyinEngine.Candidate chosen = candidates.get(absIdx);
        PinyinEngine.get().recordSelection(chosen.text());
        int take = Math.max(1, Math.min(rawPinyin.length(), chosen.consumedRawChars()));
        String takenRaw = rawPinyin.substring(0, take);
        segmentPicks.add(new SegmentPick(chosen.text(), takenRaw));
        rawPinyin.delete(0, take);
        while (!rawPinyin.isEmpty() && rawPinyin.charAt(0) == '\'') {
            rawPinyin.deleteCharAt(0);
        }
        if (rawPinyin.isEmpty()) {
            commitAllSegmentsToFocused();
        } else {
            refreshCandidates();
        }
    }

    private int totalPages() {
        return Math.max(1, (candidates.size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private void changePage(int delta) {
        int pages = totalPages();
        int next = page + delta;
        if (next >= 0 && next < pages) {
            page = next;
            int countOnPage = Math.min(PAGE_SIZE, candidates.size() - page * PAGE_SIZE);
            selectedOnPage = Math.min(selectedOnPage, Math.max(0, countOnPage - 1));
        }
    }

    public boolean onKeyPressed(GuiEventListener focused, int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_LEFT_SHIFT || key == GLFW.GLFW_KEY_RIGHT_SHIFT) {
            FieldSpec active = activeField(focused);
            if (active != null && !active.technicalAscii()) {
                shiftTapCandidate = effectiveMode(focused) != Mode.SYSTEM && (modifiers & ~GLFW.GLFW_MOD_SHIFT) == 0;
                shiftDownAtMs = System.currentTimeMillis();
            } else {
                shiftTapCandidate = false;
            }
            return false;
        }
        shiftTapCandidate = false;

        FieldSpec active = activeField(focused);
        if (active == null) {
            if (isBuiltinComposing()) clearComposition();
            return false;
        }

        Mode mode = effectiveMode(focused);

        // In System IME mode, prevent Enter/Esc from prematurely submitting chat or closing screen mid-composition!
        if (mode == Mode.SYSTEM && key>=GLFW.GLFW_KEY_SPACE && key<=GLFW.GLFW_KEY_WORLD_2)
            awaitingNativeCommit=(modifiers & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER))==0;
        if (mode == Mode.SYSTEM && nativeSnapshot.composing()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
                return true;
            }
            return false;
        }

        if (mode != Mode.BUILTIN) {
            if (isBuiltinComposing()) clearComposition();
            return false;
        }

        boolean ctrlOrCmd = (modifiers & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER | GLFW.GLFW_MOD_ALT)) != 0;
        if (ctrlOrCmd) {
            if (isBuiltinComposing() && (key == GLFW.GLFW_KEY_V || key == GLFW.GLFW_KEY_X || key == GLFW.GLFW_KEY_A)) {
                commitRawAscii(active.box());
            }
            return false;
        }

        if (!isBuiltinComposing()) {
            return false;
        }

        return switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                clearComposition();
                yield true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                commitRawAscii(active.box());
                yield true;
            }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!segmentPicks.isEmpty()) {
                    SegmentPick undone = segmentPicks.removeLast();
                    rawPinyin.insert(0, undone.consumedRaw());
                } else if (!rawPinyin.isEmpty()) {
                    rawPinyin.deleteCharAt(rawPinyin.length() - 1);
                }
                if (rawPinyin.isEmpty() && segmentPicks.isEmpty()) {
                    clearComposition();
                } else {
                    refreshCandidates();
                }
                yield true;
            }
            case GLFW.GLFW_KEY_DELETE -> {
                clearComposition();
                yield true;
            }
            case GLFW.GLFW_KEY_LEFT -> {
                if (selectedOnPage > 0) {
                    selectedOnPage--;
                } else if (page > 0) {
                    page--;
                    selectedOnPage = PAGE_SIZE - 1;
                }
                yield true;
            }
            case GLFW.GLFW_KEY_RIGHT -> {
                int countOnPage = Math.min(PAGE_SIZE, candidates.size() - page * PAGE_SIZE);
                if (selectedOnPage + 1 < countOnPage) {
                    selectedOnPage++;
                } else if (page + 1 < totalPages()) {
                    page++;
                    selectedOnPage = 0;
                }
                yield true;
            }
            case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_PAGE_UP -> {
                changePage(-1);
                yield true;
            }
            case GLFW.GLFW_KEY_DOWN, GLFW.GLFW_KEY_PAGE_DOWN, GLFW.GLFW_KEY_TAB -> {
                changePage(1);
                yield true;
            }
            // Consume Space & 1..5 in keyPressed so focused screen widgets never trigger; charTyped executes selection.
            case GLFW.GLFW_KEY_SPACE,
                 GLFW.GLFW_KEY_1, GLFW.GLFW_KEY_2, GLFW.GLFW_KEY_3, GLFW.GLFW_KEY_4, GLFW.GLFW_KEY_5,
                 GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_EQUAL -> true;
            default -> false;
        };
    }

    public boolean onKeyReleased(GuiEventListener focused, int key, int scan, int modifiers) {
        if ((key == GLFW.GLFW_KEY_LEFT_SHIFT || key == GLFW.GLFW_KEY_RIGHT_SHIFT) && shiftTapCandidate) {
            shiftTapCandidate = false;
            if (System.currentTimeMillis() - shiftDownAtMs <= 380L) {
                FieldSpec active = activeField(focused);
                if (active != null && !active.technicalAscii()) {
                    if (isBuiltinComposing()) {
                        commitRawAscii(active.box());
                    }
                    Mode cur = configuredMode();
                    if (cur == Mode.ENGLISH) {
                        setConfiguredMode(sessionLastChineseMode == Mode.ENGLISH ? Mode.SYSTEM : sessionLastChineseMode);
                    } else {
                        sessionLastChineseMode = cur;
                        setConfiguredMode(Mode.ENGLISH);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    public boolean onCharTyped(GuiEventListener focused, char ch, int modifiers) {
        shiftTapCandidate = false;
        if ((modifiers & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER | GLFW.GLFW_MOD_ALT)) != 0) {
            return false;
        }
        FieldSpec active = activeField(focused);
        if (active == null || active.technicalAscii()) return false;

        Mode mode = effectiveMode(focused);
        if (mode == Mode.SYSTEM) {
            awaitingNativeCommit = Character.UnicodeScript.of(ch) != Character.UnicodeScript.HAN;
            return false;
        }
        if (mode != Mode.BUILTIN) return false;

        EditBox box = active.box();
        if (!box.canConsumeInput()) return false;

        // Lowercase a-z starts or extends Pinyin composition (except if box starts with '/' command!)
        if (ch >= 'a' && ch <= 'z') {
            if (!isBuiltinComposing() && box.getValue().startsWith("/")) {
                return false; // Typing Minecraft command like /weather clear -> keep raw ASCII!
            }
            if (rawPinyin.length() < MAX_PREEDIT_LENGTH) {
                rawPinyin.append(ch);
                refreshCandidates();
            }
            return true;
        }

        if (isBuiltinComposing()) {
            if (ch == '\'') {
                if (!rawPinyin.isEmpty() && rawPinyin.charAt(rawPinyin.length() - 1) != '\'' && rawPinyin.length() < MAX_PREEDIT_LENGTH) {
                    rawPinyin.append('\'');
                    refreshCandidates();
                }
                return true;
            }
            if (ch == ' ') {
                if (!candidates.isEmpty()) {
                    selectCandidateAtOffset(selectedOnPage);
                } else {
                    commitRawAscii(box);
                }
                return true;
            }
            if (ch >= '1' && ch <= '5') {
                int idx = ch - '1';
                int countOnPage = Math.min(PAGE_SIZE, candidates.size() - page * PAGE_SIZE);
                if (idx < countOnPage) {
                    selectCandidateAtOffset(idx);
                }
                return true;
            }
            if (ch == '-' || ch == ',') {
                changePage(-1);
                return true;
            }
            if (ch == '=' || ch == '.') {
                changePage(1);
                return true;
            }
            // Uppercase letter or symbol typed mid-composition: flush current #1 candidate, then let symbol/char proceed!
            flushActiveCompositionToBox();
        }

        // Context-aware Chinese punctuation when typing natural Chinese prose
        String val = box.getValue();
        int cursor = Math.max(0, Math.min(val.length(), box.getCursorPosition()));
        String before = val.substring(0, cursor);
        String mapped = PinyinEngine.mapSmartPunctuation(ch, before, openDoubleQuote);
        if (mapped != null) {
            if (ch == '"') openDoubleQuote = !openDoubleQuote;
            box.insertText(mapped);
            return true;
        }
        return false;
    }

    public boolean onMouseClicked(GuiEventListener focused, double mx, double my, int button, Runnable refocusActiveBox) {
        shiftTapCandidate = false;
        if (button == 0 && pillW > 0 && mx >= pillX && mx <= pillX + pillW && my >= pillY && my <= pillY + pillH) {
            if (isBuiltinComposing()) {
                flushActiveCompositionToBox();
            }
            cycleConfiguredMode();
            if (refocusActiveBox != null) refocusActiveBox.run();
            return true;
        }

        if (barVisible && mx >= barX && mx <= barX + barW && my >= barY && my <= barY + barH) {
            if (button==0 && effectiveMode(focused)==Mode.SYSTEM) {
                var field=activeField(focused);
                if (field==null || field.box()!=suggestionField || !suggestionValue.equals(field.box().getValue())
                        || suggestionCursor!=field.box().getCursorPosition() || !field.box().getHighlighted().isEmpty()) return true;
                for (var hit:candidateBoxes) if (hit.contains(mx,my)) {
                    var box=field.box();
                    if (awaitingNativeCommit || SystemImeBridge.isComposing(Minecraft.getInstance().getWindow().getWindow())) return true;
                    box.setHighlightPos(suggestionCursor-nativeExtras.replace().length());
                    box.insertText(nativeExtras.words().get(hit.pageOffset()));
                    nativeSnapshot=SystemImeBridge.NativeSnapshot.EMPTY;
                    candidateBoxes.clear();
                    if (refocusActiveBox!=null) refocusActiveBox.run();
                    return true;
                }
            }
            if (button == 0 && isBuiltinComposing()) {
                if (prevBtnW > 0 && mx >= prevBtnX && mx <= prevBtnX + prevBtnW && my >= prevBtnY && my <= prevBtnY + prevBtnH) {
                    changePage(-1);
                    if (refocusActiveBox != null) refocusActiveBox.run();
                    return true;
                }
                if (nextBtnW > 0 && mx >= nextBtnX && mx <= nextBtnX + nextBtnW && my >= nextBtnY && my <= nextBtnY + nextBtnH) {
                    changePage(1);
                    if (refocusActiveBox != null) refocusActiveBox.run();
                    return true;
                }
                for (CandidateHitBox cb : candidateBoxes) {
                    if (cb.contains(mx, my)) {
                        selectCandidateAtOffset(cb.pageOffset());
                        if (refocusActiveBox != null) refocusActiveBox.run();
                        return true;
                    }
                }
            }
            return true;
        }

        // Clicking any normal UI button/card/scrollbar outside the IME popup while composing:
        // auto-flush the active candidate into the EditBox and return false so the clicked UI element works immediately!
        if (isBuiltinComposing()) {
            flushActiveCompositionToBox();
        }
        return false;
    }

    public boolean onMouseScrolled(double mx, double my, double vertical) {
        if (barVisible && isBuiltinComposing() && mx >= barX && mx <= barX + barW && my >= barY && my <= barY + barH) {
            changePage(vertical < 0 ? 1 : -1);
            return true;
        }
        return false;
    }

    public void onScreenRemoved() {
        clearComposition();
        nativeSnapshot = SystemImeBridge.NativeSnapshot.EMPTY;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null) {
            SystemImeBridge.cancelComposition(mc.getWindow().getWindow());
        }
    }

    /** Synchronizes native OS IME state, draws optional mode pill, and renders floating candidate overlay above all widgets. */
    public void render(GuiGraphics g, Font font, int screenW, int screenH, int mx, int my, GuiEventListener focused) {
        Minecraft mc = Minecraft.getInstance();
        long glfwWin = (mc != null && mc.getWindow() != null) ? mc.getWindow().getWindow() : 0L;
        double guiScale = (mc != null && mc.getWindow() != null) ? mc.getWindow().getGuiScale() : 2.0;

        FieldSpec active = activeField(focused);
        Mode mode = effectiveMode(focused);

        if (active == null) {
            if (isBuiltinComposing()) clearComposition();
            nativeSnapshot = SystemImeBridge.NativeSnapshot.EMPTY;
            SystemImeBridge.setNativeImeEnabled(glfwWin, false);
        } else if (mode == Mode.SYSTEM) {
            if (isBuiltinComposing()) clearComposition();
            SystemImeBridge.setNativeImeEnabled(glfwWin, true);
            int caretGuiX = estimateCaretX(font, active.box());
            boolean multiLine = active.box() instanceof ComposerBox composer && composer.isExpanded();
            int caretGuiY = multiLine ? ((ComposerBox) active.box()).caretScreenY() : active.box().getY();
            int lineHeight = multiLine ? ComposerLayout.LINE_HEIGHT + 2 : active.box().getHeight();
            nativeSnapshot = SystemImeBridge.syncCursorAndPoll(
                glfwWin,
                (int) Math.round(caretGuiX * guiScale),
                (int) Math.round(caretGuiY * guiScale),
                (int) Math.round(lineHeight * guiScale)
            );
        } else {
            nativeSnapshot = SystemImeBridge.NativeSnapshot.EMPTY;
            SystemImeBridge.setNativeImeEnabled(glfwWin, false);
        }

        if (pillW > 0) {
            renderModePill(g, font, mx, my, active != null && active.technicalAscii());
        }

        barVisible = false;
        candidateBoxes.clear();
        prevBtnW = 0;
        nextBtnW = 0;

        if (active == null) return;

        if (mode == Mode.BUILTIN && isBuiltinComposing()) {
            renderBuiltinBar(g, font, active.box(), screenW, screenH, mx, my);
        } else if (mode == Mode.SYSTEM) {
            var box=active.box();
            var value=box.getValue();
            int cursor=box.getCursorPosition();
            nativeExtras = ModWordIndex.current.suggestions(value, cursor, awaitingNativeCommit || nativeSnapshot.composing(), !box.getHighlighted().isEmpty());
            suggestionField=box; suggestionCursor=cursor; suggestionValue=value;
            if (!nativeExtras.words().isEmpty()) renderModCompletions(g, font, box, screenW, screenH);
        }
    }

    private void renderModePill(GuiGraphics g, Font font, int mx, int my, boolean autoTechnicalAscii) {
        Mode cfg = configuredMode();
        boolean hover = mx >= pillX && mx <= pillX + pillW && my >= pillY && my <= pillY + pillH;
        String label;
        int accent;
        int fg;
        if (autoTechnicalAscii) {
            label = "EN";
            accent = 0xFF5D7694;
            fg = 0xFFB8C9DC;
        } else {
            switch (cfg) {
                case BUILTIN -> {
                    label = AgentUi.tr("ime.short_builtin").getString();
                    accent = AgentUi.ACCENT_BLUE;
                    fg = 0xFFD9F0FF;
                }
                case SYSTEM -> {
                    label = AgentUi.tr("ime.short_system").getString();
                    accent = AgentUi.ACCENT_GREEN;
                    fg = 0xFFD6FAEA;
                }
                default -> {
                    label = "EN";
                    accent = 0xFF6B7F96;
                    fg = 0xFFD4E0EE;
                }
            }
        }
        int bg = hover ? 0xE01D3148 : 0xCC101B29;
        g.fill(pillX, pillY, pillX + pillW, pillY + pillH, bg);
        g.fill(pillX, pillY, pillX + pillW, pillY + 1, accent);
        g.fill(pillX, pillY + pillH - 1, pillX + pillW, pillY + pillH, 0x663B5978);
        int tw = font.width(label);
        g.drawString(font, label, pillX + (pillW - tw) / 2, pillY + (pillH - 8) / 2, fg, false);

        if (hover) {
            String tipKey = autoTechnicalAscii ? "ime.tip_ascii_lock" : switch (cfg) {
                case BUILTIN -> "ime.tip_builtin";
                case SYSTEM -> "ime.tip_system";
                case ENGLISH -> "ime.tip_en";
            };
            g.pose().pushPose();
            g.pose().translate(0, 0, 420);
            g.renderTooltip(font, AgentUi.tr(tipKey), mx, my);
            g.pose().popPose();
        }
    }

    private void renderBuiltinBar(GuiGraphics g, Font font, EditBox box, int screenW, int screenH, int mx, int my) {
        StringBuilder preeditLine = new StringBuilder();
        for (SegmentPick p : segmentPicks) preeditLine.append(p.chosenText());
        if (!formattedPreedit.isEmpty()) {
            if (!preeditLine.isEmpty()) preeditLine.append(' ');
            preeditLine.append(formattedPreedit);
        } else {
            preeditLine.append(rawPinyin);
        }
        String preeditStr = preeditLine.toString();

        int pages = totalPages();
        int startIdx = page * PAGE_SIZE;
        int endIdx = Math.min(candidates.size(), startIdx + PAGE_SIZE);

        int candRowW = 8;
        List<String> labels = new ArrayList<>(endIdx - startIdx);
        for (int i = startIdx; i < endIdx; i++) {
            String lbl = (i - startIdx + 1) + "." + candidates.get(i).text();
            labels.add(lbl);
            candRowW += font.width(lbl) + 12;
        }
        if (labels.isEmpty()) {
            String rawHint = AgentUi.tr("ime.enter_raw").getString();
            labels.add(rawHint);
            candRowW += font.width(rawHint) + 12;
        }

        String pageStr = pages > 1 ? (page + 1) + "/" + pages : "";
        int navAreaW = pages > 1 ? (font.width(pageStr) + 34) : 0;
        int topRowW = font.width(preeditStr) + 18 + navAreaW;

        barW = Math.min(screenW - 12, Math.max(128, Math.max(topRowW, candRowW + 6)));
        barH = 34;

        int caretX = estimateCaretX(font, box);
        barX = Math.max(6, Math.min(caretX - 6, screenW - barW - 6));
        barY = (box.getY() - barH - 4 >= 6) ? (box.getY() - barH - 4) : Math.min(screenH - barH - 4, box.getY() + box.getHeight() + 4);
        barVisible = true;

        g.pose().pushPose();
        g.pose().translate(0, 0, 400);

        // Elevated dark-glass container
        g.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, 0xCC060B12);
        g.fill(barX, barY, barX + barW, barY + barH, 0xF2101B2A);
        g.fill(barX, barY, barX + barW, barY + 2, AgentUi.ACCENT_BLUE);
        g.fill(barX + 4, barY + 15, barX + barW - 4, barY + 16, 0x443E5E82);

        // Preedit string + caret indicator
        int preeditSpace = Math.max(0, barW - navAreaW - font.width("▏") - 12);
        g.drawString(font, font.plainSubstrByWidth(preeditStr, preeditSpace, true) + "▏", barX + 6, barY + 4, 0xFF9AD8FF, false);

        // Page indicator & clickable < > buttons
        if (pages > 1) {
            int rightEdge = barX + barW - 5;
            nextBtnW = 11;
            nextBtnH = 11;
            nextBtnX = rightEdge - nextBtnW;
            nextBtnY = barY + 3;

            prevBtnW = 11;
            prevBtnH = 11;
            prevBtnX = nextBtnX - prevBtnW - 2;
            prevBtnY = barY + 3;

            int pw = font.width(pageStr);
            g.drawString(font, pageStr, prevBtnX - pw - 4, barY + 4, 0xFF8CA3BE, false);

            boolean canPrev = page > 0;
            boolean canNext = page + 1 < pages;
            boolean hoverPrev = canPrev && mx >= prevBtnX && mx <= prevBtnX + prevBtnW && my >= prevBtnY && my <= prevBtnY + prevBtnH;
            boolean hoverNext = canNext && mx >= nextBtnX && mx <= nextBtnX + nextBtnW && my >= nextBtnY && my <= nextBtnY + nextBtnH;

            g.fill(prevBtnX, prevBtnY, prevBtnX + prevBtnW, prevBtnY + prevBtnH, hoverPrev ? 0xD0254363 : 0x8018293D);
            g.drawString(font, "‹", prevBtnX + 3, prevBtnY + 1, canPrev ? 0xFFD9EEFF : 0xFF516378, false);

            g.fill(nextBtnX, nextBtnY, nextBtnX + nextBtnW, nextBtnY + nextBtnH, hoverNext ? 0xD0254363 : 0x8018293D);
            g.drawString(font, "›", nextBtnX + 3, nextBtnY + 1, canNext ? 0xFFD9EEFF : 0xFF516378, false);
        }

        // Candidate pills
        int cx = barX + 5;
        int cy = barY + 18;
        if (candidates.isEmpty()) {
            g.drawString(font, labels.getFirst(), cx + 2, cy + 2, 0xFF8CA3BE, false);
        } else {
            for (int i = 0; i < labels.size(); i++) {
                String lbl = labels.get(i);
                if (i == 0 && font.width(lbl) + 17 > barW) {
                    lbl = font.plainSubstrByWidth(lbl, Math.max(0, barW - 17 - font.width("…"))) + "…";
                }
                int cw = font.width(lbl) + 8;
                if (cx + cw > barX + barW - 4 && i > 0) break;
                boolean selected = (i == selectedOnPage);
                boolean hover = mx >= cx && mx <= cx + cw && my >= cy && my <= cy + 13;
                if (selected || hover) {
                    g.fill(cx, cy, cx + cw, cy + 13, selected ? 0xD81F446A : 0x991B3350);
                    if (selected) {
                        g.fill(cx, cy + 12, cx + cw, cy + 13, 0xFF7AD0FF);
                    }
                }
                int textColor = selected ? 0xFFFFFFFF : (hover ? 0xFFE3F2FF : 0xFFC7D7EA);
                g.drawString(font, lbl, cx + 4, cy + 2, textColor, false);
                candidateBoxes.add(new CandidateHitBox(cx, cy, cw, 13, i));
                cx += cw + 4;
            }
        }

        g.pose().popPose();
    }

    private void renderModCompletions(GuiGraphics g, Font font, EditBox box, int screenW, int screenH) {
        int contentWidth = font.width(AgentUi.tr("ime.mod_words")) + 14;
        for (var word : nativeExtras.words()) contentWidth += font.width(word) + 8;
        barW = Math.min(screenW - 12, contentWidth);
        barH = 18;
        int caretX = estimateCaretX(font, box);
        barX = Math.max(6, Math.min(caretX - 4, screenW - barW - 6));
        barY = (box.getY() - barH - 4 >= 6) ? (box.getY() - barH - 4) : Math.min(screenH - barH - 4, box.getY() + box.getHeight() + 4);
        barVisible = true;

        g.pose().pushPose();
        g.pose().translate(0, 0, 400);

        g.fill(barX - 1, barY - 1, barX + barW + 1, barY + barH + 1, 0xCC060B12);
        g.fill(barX, barY, barX + barW, barY + barH, 0xEE101E28);
        g.fill(barX, barY, barX + barW, barY + 2, AgentUi.ACCENT_GREEN);
        int cy=barY+4,cx=barX+5;
        var label=AgentUi.tr("ime.mod_words");
        g.drawString(font,label,cx,cy,0xFF88DAB1,false);
        cx+=font.width(label)+6;
        for (int i=0;i<nativeExtras.words().size();i++) {
            String word=nativeExtras.words().get(i);
            int remaining=barX+barW-3-cx;
            if(remaining<14) break;
            var visible=font.plainSubstrByWidth(word,remaining-4);
            int width=font.width(visible)+5;
            g.drawString(font,visible,cx+2,cy,0xFFE4F6EC,false);
            candidateBoxes.add(new CandidateHitBox(cx,cy-2,width,14,i)); cx+=width+3;
        }
        g.pose().popPose();
    }

    private static int estimateCaretX(Font font, EditBox box) {
        if (box instanceof ComposerBox composer && composer.isExpanded()) {
            return Math.min(composer.caretScreenX(), box.getX() + box.getWidth() - 10);
        }
        String val = box.getValue();
        int cur = Math.max(0, Math.min(val.length(), box.getCursorPosition()));
        int textPx = font.width(val.substring(0, cur));
        return Math.max(box.getX() + 4, Math.min(box.getX() + 4 + textPx, box.getX() + box.getWidth() - 10));
    }
}

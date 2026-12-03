package top.goldgom.aibotassist.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Pure layout math for the resizable chat composer (soft wrapping and height snapping). */
public final class ComposerLayout {
    public static final int COMPACT_HEIGHT = 20;
    public static final int LINE_HEIGHT = 10;
    public static final int PADDING = 4;

    private ComposerLayout() {}

    /**
     * Soft-wraps text to a pixel width and returns the start offset of every visual line (always starts with 0).
     * Latin text prefers breaking after a space; CJK and long tokens break at any code point.
     */
    public static List<Integer> wrap(String text, int maxWidth, ToIntFunction<String> width) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        if (text == null || text.isEmpty()) return starts;
        int limit = Math.max(1, maxWidth);
        int lineStart = 0;
        int lineWidth = 0;
        int lastSpaceEnd = -1;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (cp == '\n') {
                starts.add(next);
                lineStart = next;
                lineWidth = 0;
                lastSpaceEnd = -1;
                i = next;
                continue;
            }
            int w = width.applyAsInt(text.substring(i, next));
            if (lineWidth + w > limit && i > lineStart && cp != ' ') {
                int breakAt = (lastSpaceEnd > lineStart && lastSpaceEnd <= i) ? lastSpaceEnd : i;
                starts.add(breakAt);
                lineStart = breakAt;
                lineWidth = width.applyAsInt(text.substring(breakAt, i));
                lastSpaceEnd = -1;
            }
            lineWidth += w;
            if (cp == ' ') lastSpaceEnd = next;
            i = next;
        }
        return starts;
    }

    /** Exclusive end offset of a visual line, excluding a trailing hard line break. */
    public static int lineEnd(String text, List<Integer> starts, int line) {
        int end = line + 1 < starts.size() ? starts.get(line + 1) : text.length();
        if (end > starts.get(line) && text.charAt(end - 1) == '\n') end--;
        return end;
    }

    /** Visual line containing the caret offset. */
    public static int lineOf(List<Integer> starts, int offset) {
        int line = 0;
        for (int i = 1; i < starts.size(); i++) {
            if (starts.get(i) <= offset) line = i;
            else break;
        }
        return line;
    }

    /** Clamps a requested composer height and snaps it to compact or a whole number of text lines. */
    public static int snapHeight(int requested, int maxHeight) {
        int max = Math.max(COMPACT_HEIGHT, maxHeight);
        if (requested <= COMPACT_HEIGHT + 4) return COMPACT_HEIGHT;
        int maxLines = Math.max(2, (max - PADDING * 2) / LINE_HEIGHT);
        int lines = Math.round((requested - PADDING * 2) / (float) LINE_HEIGHT);
        lines = Math.max(2, Math.min(maxLines, lines));
        int snapped = PADDING * 2 + lines * LINE_HEIGHT;
        return snapped > max ? COMPACT_HEIGHT : snapped;
    }

    public static boolean expanded(int height) {
        return height > COMPACT_HEIGHT + 4;
    }
}

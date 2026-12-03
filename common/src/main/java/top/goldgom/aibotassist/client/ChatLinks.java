package top.goldgom.aibotassist.client;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Parses inline Markdown and bare HTTP/HTTPS URLs into clickable Minecraft {@link Component}s.
 * Only validated {@code http://} and {@code https://} URIs without embedded credentials receive {@link ClickEvent}s.
 */
public final class ChatLinks {
    public static final int LINK_COLOR = 0x58C4FF;
    public static final int CODE_COLOR = 0x8BE9FD;

    public enum Kind { PLAIN, BOLD, CODE, LINK }

    public record Span(Kind kind, String text, String url) {}

    private static final String CJK_STOP_CHARS = "。，、；：！？“”‘’（）【】《》「」『』";
    private static final String TRAILING_PUNCT = ".,;:!?\"'";

    private ChatLinks() {}

    /** Validates and normalizes an external HTTP/HTTPS URL into safe RFC-3986 ASCII form, or returns {@code null}. */
    public static String sanitizeHttpUrl(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() < 8 || s.length() > 2048) return null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c) || c == '<' || c == '>' || c == '"' || c == '`') {
                return null;
            }
        }
        if (!s.regionMatches(true, 0, "https://", 0, 8) && !s.regionMatches(true, 0, "http://", 0, 7)) {
            return null;
        }
        try {
            URI uri = new URI(s);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                return null;
            }
            if (uri.getRawUserInfo() != null) return null;
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                String auth = uri.getRawAuthority();
                if (auth == null || auth.isBlank() || auth.contains("@")) return null;
                String hostPart = auth;
                int colon = hostPart.lastIndexOf(':');
                if (colon > 0 && !hostPart.contains("]")) hostPart = hostPart.substring(0, colon);
                if (hostPart.isBlank() || hostPart.startsWith(".") || !hostPart.contains(".")) return null;
            }
            return uri.toASCIIString();
        } catch (URISyntaxException ex) {
            return null;
        }
    }

    public static Style linkStyle(Style base, String safeUrl, String displayUrl) {
        return base
            .withColor(LINK_COLOR)
            .withUnderlined(true)
            .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, safeUrl))
            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(displayUrl)));
    }

    /** Formats inline Markdown (links, bold, inline code, and bare HTTP/HTTPS URLs) into a styled {@link Component}. */
    public static Component parseInline(String line, Style baseStyle) {
        if (line == null || line.isEmpty()) return Component.empty();
        MutableComponent out = Component.empty();
        for (Span span : tokenize(line)) {
            switch (span.kind()) {
                case PLAIN -> out.append(Component.literal(span.text()).withStyle(baseStyle));
                case CODE -> out.append(Component.literal(span.text()).withStyle(baseStyle.withColor(CODE_COLOR)));
                case BOLD -> out.append(parseInline(span.text(), baseStyle.withBold(true)));
                case LINK -> out.append(Component.literal(span.text()).withStyle(linkStyle(baseStyle, span.url(), span.url())));
            }
        }
        return out;
    }

    /** Formats a fenced code line while keeping any embedded HTTP/HTTPS URLs clickable. */
    public static Component parseCodeLine(String codeLine) {
        if (codeLine == null || codeLine.isEmpty()) return Component.literal(" ");
        Style codeBase = Style.EMPTY.withColor(0xA6E3FF);
        MutableComponent out = Component.empty();
        int i = 0, n = codeLine.length();
        StringBuilder plain = new StringBuilder();
        while (i < n) {
            int urlEnd = scanBareUrlEnd(codeLine, i);
            if (urlEnd > i) {
                String rawUrl = trimTrailingUrlPunct(codeLine.substring(i, urlEnd));
                String safe = sanitizeHttpUrl(rawUrl);
                if (safe != null) {
                    if (!plain.isEmpty()) {
                        out.append(Component.literal(plain.toString()).withStyle(codeBase));
                        plain.setLength(0);
                    }
                    out.append(Component.literal(rawUrl).withStyle(linkStyle(codeBase, safe, safe)));
                    i += rawUrl.length();
                    continue;
                }
            }
            plain.append(codeLine.charAt(i++));
        }
        if (!plain.isEmpty()) out.append(Component.literal(plain.toString()).withStyle(codeBase));
        return out;
    }

    /** Tokenizes a single line into plain text, inline code, bold containers, and validated links. */
    public static List<Span> tokenize(String line) {
        List<Span> spans = new ArrayList<>();
        if (line == null || line.isEmpty()) return spans;
        int i = 0, n = line.length();
        StringBuilder plain = new StringBuilder();

        while (i < n) {
            char c = line.charAt(i);

            // 1) Inline code `...` (if the entire span is a valid URL, make it a clickable link!)
            if (c == '`') {
                int end = line.indexOf('`', i + 1);
                if (end > i + 1) {
                    flushPlain(spans, plain);
                    String inner = line.substring(i + 1, end);
                    String asUrl = sanitizeHttpUrl(inner.trim());
                    if (asUrl != null) {
                        spans.add(new Span(Kind.LINK, inner.trim(), asUrl));
                    } else {
                        spans.add(new Span(Kind.CODE, inner, null));
                    }
                    i = end + 1;
                    continue;
                }
            }

            // 2) Bold **...** (recursively parsed by parseInline so links inside bold also work)
            if (c == '*' && i + 1 < n && line.charAt(i + 1) == '*') {
                int end = line.indexOf("**", i + 2);
                if (end > i + 2) {
                    flushPlain(spans, plain);
                    spans.add(new Span(Kind.BOLD, line.substring(i + 2, end), null));
                    i = end + 2;
                    continue;
                }
            }

            // 3) Markdown link [label](https://...) or ![alt](https://...)
            if ((c == '[' || (c == '!' && i + 1 < n && line.charAt(i + 1) == '['))) {
                int openBracket = c == '!' ? i + 1 : i;
                int closeBracket = findClosingBracket(line, openBracket + 1);
                if (closeBracket > openBracket && closeBracket + 1 < n && line.charAt(closeBracket + 1) == '(') {
                    int closeParen = findClosingUrlParen(line, closeBracket + 2);
                    if (closeParen > closeBracket + 2) {
                        String rawLabel = line.substring(openBracket + 1, closeBracket);
                        String rawUrl = line.substring(closeBracket + 2, closeParen).trim();
                        String safeUrl = sanitizeHttpUrl(rawUrl);
                        if (safeUrl != null) {
                            flushPlain(spans, plain);
                            String display = rawLabel.isBlank() ? rawUrl : rawLabel;
                            spans.add(new Span(Kind.LINK, display, safeUrl));
                            i = closeParen + 1;
                            continue;
                        }
                    }
                }
            }

            // 4) Bare http:// or https:// URL
            if ((i == 0 || !isAsciiWordChar(line.charAt(i - 1)))) {
                int urlEnd = scanBareUrlEnd(line, i);
                if (urlEnd > i) {
                    String rawUrl = trimTrailingUrlPunct(line.substring(i, urlEnd));
                    String safeUrl = sanitizeHttpUrl(rawUrl);
                    if (safeUrl != null) {
                        flushPlain(spans, plain);
                        spans.add(new Span(Kind.LINK, rawUrl, safeUrl));
                        i += rawUrl.length();
                        continue;
                    }
                }
            }

            plain.append(c);
            i++;
        }
        flushPlain(spans, plain);
        return List.copyOf(spans);
    }

    private static void flushPlain(List<Span> out, StringBuilder plain) {
        if (!plain.isEmpty()) {
            out.add(new Span(Kind.PLAIN, plain.toString(), null));
            plain.setLength(0);
        }
    }

    private static boolean isAsciiWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static int findClosingBracket(String line, int start) {
        int limit = Math.min(line.length(), start + 240);
        int depth = 0;
        for (int j = start; j < limit; j++) {
            char ch = line.charAt(j);
            if (ch == '`') return -1;
            if (ch == '[') depth++;
            else if (ch == ']') {
                if (depth == 0) return j;
                depth--;
            }
        }
        return -1;
    }

    private static int findClosingUrlParen(String line, int start) {
        int n = line.length();
        int depth = 0;
        for (int k = start; k < n; k++) {
            char ch = line.charAt(k);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) return -1;
            if (ch == '(') depth++;
            else if (ch == ')') {
                if (depth == 0) return k;
                depth--;
            }
        }
        return -1;
    }

    private static int scanBareUrlEnd(String s, int start) {
        int schemeLen = 0;
        if (s.regionMatches(true, start, "https://", 0, 8)) schemeLen = 8;
        else if (s.regionMatches(true, start, "http://", 0, 7)) schemeLen = 7;
        if (schemeLen == 0) return start;

        int n = s.length();
        int j = start + schemeLen;
        while (j < n) {
            char ch = s.charAt(j);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)
                    || ch > 127
                    || ch == '<' || ch == '>' || ch == '"' || ch == '`'
                    || CJK_STOP_CHARS.indexOf(ch) >= 0) {
                break;
            }
            j++;
        }
        return j > start + schemeLen ? j : start;
    }

    static String trimTrailingUrlPunct(String candidate) {
        int end = candidate.length();
        while (end > 0) {
            char last = candidate.charAt(end - 1);
            if (TRAILING_PUNCT.indexOf(last) >= 0) {
                end--;
                continue;
            }
            if (last == ')' && countChar(candidate, 0, end, ')') > countChar(candidate, 0, end, '(')) {
                end--;
                continue;
            }
            if (last == ']' && countChar(candidate, 0, end, ']') > countChar(candidate, 0, end, '[')) {
                end--;
                continue;
            }
            break;
        }
        return candidate.substring(0, end);
    }

    private static int countChar(String s, int from, int to, char target) {
        int c = 0;
        for (int i = from; i < to; i++) if (s.charAt(i) == target) c++;
        return c;
    }

    public static String ellipsize(String url, int maxChars) {
        if (url == null || url.length() <= maxChars) return url == null ? "" : url;
        return url.substring(0, Math.max(12, maxChars - 1)) + "…";
    }
}

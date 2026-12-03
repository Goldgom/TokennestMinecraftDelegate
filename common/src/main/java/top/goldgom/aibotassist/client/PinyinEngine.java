package top.goldgom.aibotassist.client;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import top.goldgom.aibotassist.api.client.InputWord;

/**
 * Built-in Chinese Pinyin engine for local chat input.
 * Supports continuous full Pinyin, prefix Pinyin, initialisms (Jianpin, e.g. "hsd" -> "红石灯"),
 * whole-sentence synthesis, step-by-step segment selection, and in-session LRU frequency boost.
 */
public final class PinyinEngine {
    public record Candidate(String text, int consumedRawChars, boolean fullMatch) {}

    public record QueryResult(String formattedPreedit, List<Candidate> candidates) {
        public boolean empty() {
            return candidates.isEmpty();
        }
    }

    private record WordEntry(String text, String[] syllables, String joined, String initials, int baseRank) {}

    public record SyllableToken(String text, int rawStart, int rawEnd, boolean exactSyllable) {}

    private static volatile PinyinEngine INSTANCE;

    private final Map<String, List<String>> syllableToChars;
    private final List<InputWord> bundledWords;
    private volatile WordIndex index;
    private record WordIndex(Map<String, List<WordEntry>> byJoined, Map<String, List<WordEntry>> byInitials,
                             Map<Character, List<WordEntry>> byFirst, Map<String, List<String>> chars) {}
    private final Map<String, Long> userBoost = new ConcurrentHashMap<>();
    private long boostClock;

    private PinyinEngine(
        Map<String, List<String>> syllableToChars,
        List<InputWord> words
    ) {
        this.syllableToChars = syllableToChars;
        this.bundledWords = words;
        setVocabulary(List.of());
    }

    void setVocabulary(Collection<InputWord> extraWords) {
        var words = new LinkedHashSet<>(bundledWords);
        words.addAll(extraWords);
        Map<String, List<WordEntry>> byJoined = new HashMap<>();
        Map<String, List<WordEntry>> byInit = new HashMap<>();
        Map<Character, List<WordEntry>> byFirst = new HashMap<>();
        Map<String, LinkedHashSet<String>> extraChars = new HashMap<>();
        int rank = 0;
        for (InputWord word : words) {
            String[] syllables = word.pinyin().split("'");
            if (syllables.length == 1 && word.text().codePointCount(0, word.text().length()) == 1) {
                extraChars.computeIfAbsent(word.pinyin(), ignored -> new LinkedHashSet<>()).add(word.text());
                continue;
            }
            StringBuilder initials = new StringBuilder();
            for (String syllable : syllables) initials.append(syllable.charAt(0));
            var w = new WordEntry(word.text(), syllables, String.join("", syllables), initials.toString(), rank++);
            byJoined.computeIfAbsent(w.joined(), k -> new ArrayList<>()).add(w);
            byInit.computeIfAbsent(w.initials(), k -> new ArrayList<>()).add(w);
            byFirst.computeIfAbsent(w.joined().charAt(0), k -> new ArrayList<>()).add(w);
        }
        var chars = new LinkedHashMap<>(syllableToChars);
        extraChars.forEach((reading, additions) -> {
            var original = chars.getOrDefault(reading, List.of());
            var merged = new LinkedHashSet<String>();
            if (!original.isEmpty()) merged.add(original.getFirst());
            merged.addAll(additions);
            merged.addAll(original);
            chars.put(reading, List.copyOf(merged));
        });
        index = new WordIndex(byJoined, byInit, byFirst, chars);
    }

    public static PinyinEngine get() {
        PinyinEngine inst = INSTANCE;
        if (inst != null) return inst;
        synchronized (PinyinEngine.class) {
            if (INSTANCE == null) {
                INSTANCE = loadFromResource("/aibotassist/ime/pinyin_dict.txt");
            }
            return INSTANCE;
        }
    }

    static PinyinEngine loadFromResource(String resourcePath) {
        Map<String, List<String>> chars = new LinkedHashMap<>();
        List<InputWord> wordList = new ArrayList<>();
        try (InputStream in = PinyinEngine.class.getResourceAsStream(resourcePath)) {
            if (in != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String section = "";
                    String line;
                    while ((line = br.readLine()) != null) {
                        String t = line.trim();
                        if (t.isEmpty() || t.startsWith("#")) continue;
                        if (t.equals("@CHARS") || t.equals("@WORDS")) {
                            section = t;
                            continue;
                        }
                        int eq = t.indexOf('=');
                        if (eq <= 0 || eq == t.length() - 1) continue;
                        String key = t.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                        String val = t.substring(eq + 1).trim();
                        if ("@CHARS".equals(section)) {
                            List<String> list = new ArrayList<>(val.length());
                            for (int i = 0; i < val.length(); ) {
                                int cp = val.codePointAt(i);
                                list.add(new String(Character.toChars(cp)));
                                i += Character.charCount(cp);
                            }
                            chars.put(key, Collections.unmodifiableList(list));
                        } else if ("@WORDS".equals(section)) {
                            wordList.add(new InputWord(val, key));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Degrade gracefully to empty engine if resource missing
        }
        // Provide u-alias fallback for lv/nv/lue/nue when user types lu/nu/lue/nue
        addUmlautAliases(chars);
        return new PinyinEngine(chars, wordList);
    }

    private static void addUmlautAliases(Map<String, List<String>> chars) {
        String[][] pairs = {{"lu", "lv"}, {"nu", "nv"}};
        for (String[] pair : pairs) {
            List<String> base = chars.get(pair[0]);
            List<String> umlaut = chars.get(pair[1]);
            if (base != null && umlaut != null) {
                LinkedHashSet<String> merged = new LinkedHashSet<>(base);
                merged.addAll(umlaut);
                chars.put(pair[0], List.copyOf(merged));
            }
        }
    }

    public void recordSelection(String text) {
        if (text == null || text.isBlank()) return;
        userBoost.put(text, ++boostClock);
    }

    /** Segments raw lowercase Pinyin (with optional apostrophes) into syllable tokens preserving exact raw offsets. */
    public List<SyllableToken> segment(String raw) {
        return segment(raw, index.chars().keySet());
    }

    private List<SyllableToken> segment(String raw, Set<String> validSyllables) {
        if (raw == null || raw.isEmpty()) return List.of();
        List<SyllableToken> tokens = new ArrayList<>();
        int n = raw.length();
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            if (c == '\'') {
                i++;
                continue;
            }
            if (c < 'a' || c > 'z') {
                tokens.add(new SyllableToken(String.valueOf(c), i, i + 1, false));
                i++;
                continue;
            }
            int chunkEnd = i;
            while (chunkEnd < n && raw.charAt(chunkEnd) >= 'a' && raw.charAt(chunkEnd) <= 'z') {
                chunkEnd++;
            }
            segmentChunk(raw, i, chunkEnd, tokens, validSyllables);
            i = chunkEnd;
        }
        return tokens;
    }

    private void segmentChunk(String raw, int start, int end, List<SyllableToken> out, Set<String> validSyllables) {
        int pos = start;
        while (pos < end) {
            int maxLen = Math.min(6, end - pos);
            int chosenLen = 0;
            for (int len = maxLen; len >= 1; len--) {
                String sub = normalizeV(raw.substring(pos, pos + len));
                if (validSyllables.contains(sub)) {
                    // Disambiguate consonant-vowel boundary: e.g. "fangan" -> "fang'an" vs "fan'gan",
                    // "xi'an" vs "xian", "ji'xu" vs "jix'u" (already invalid):
                    // Avoid leaving an unparseable orphan consonant if a shorter valid split makes the next syllable valid!
                    if (len >= 3 && pos + len < end) {
                        char nextChar = raw.charAt(pos + len);
                        char tailChar = sub.charAt(sub.length() - 1);
                        if ((tailChar == 'n' || tailChar == 'g' || tailChar == 'r') && isVowel(nextChar)) {
                            String shorter = normalizeV(raw.substring(pos, pos + len - 1));
                            if (validSyllables.contains(shorter) && startsValidSyllable(raw, pos + len - 1, end, validSyllables)) {
                                // Keep longer if pos+len ALSO starts a valid syllable AND a known word prefers longer
                                if (!startsValidSyllable(raw, pos + len, end, validSyllables)) {
                                    chosenLen = len - 1;
                                    break;
                                }
                            }
                        }
                    }
                    chosenLen = len;
                    break;
                }
            }
            if (chosenLen > 0) {
                String sub = normalizeV(raw.substring(pos, pos + chosenLen));
                out.add(new SyllableToken(sub, pos, pos + chosenLen, true));
                pos += chosenLen;
            } else {
                // Partial syllable prefix (e.g. "zh", "ch", "sh", or single consonant initial "h", "j", "q", "x")
                int prefixLen = 1;
                if (pos + 2 <= end) {
                    String two = raw.substring(pos, pos + 2);
                    if ("zh".equals(two) || "ch".equals(two) || "sh".equals(two)) {
                        prefixLen = 2;
                    }
                }
                // Or if remaining tail is a prefix of a valid syllable at the very end of input
                for (int len = Math.min(5, end - pos); len > prefixLen; len--) {
                    String tail = normalizeV(raw.substring(pos, pos + len));
                    if (isSyllablePrefix(tail, validSyllables)) {
                        prefixLen = len;
                        break;
                    }
                }
                out.add(new SyllableToken(normalizeV(raw.substring(pos, pos + prefixLen)), pos, pos + prefixLen, false));
                pos += prefixLen;
            }
        }
    }

    private static boolean isVowel(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'v';
    }

    private boolean startsValidSyllable(String raw, int pos, int end, Set<String> validSyllables) {
        for (int len = Math.min(6, end - pos); len >= 1; len--) {
            if (validSyllables.contains(normalizeV(raw.substring(pos, pos + len)))) return true;
        }
        return false;
    }

    private boolean isSyllablePrefix(String prefix, Set<String> validSyllables) {
        for (String s : validSyllables) {
            if (s.startsWith(prefix)) return true;
        }
        return false;
    }

    private static String normalizeV(String s) {
        if (s.indexOf('v') < 0) return s;
        if (s.startsWith("lv") || s.startsWith("nv")) return s;
        return s.replace("v", "u");
    }

    public QueryResult query(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return new QueryResult("", List.of());
        }
        String cleaned = rawInput.toLowerCase(Locale.ROOT);
        var vocabulary = index;
        List<SyllableToken> tokens = segment(cleaned, vocabulary.chars().keySet());
        if (tokens.isEmpty()) {
            return new QueryResult(rawInput, List.of());
        }

        StringBuilder preedit = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            if (i > 0) preedit.append('\'');
            preedit.append(tokens.get(i).text());
        }

        String plainLetters = cleaned.replace("'", "");
        String uNormalizedLetters = plainLetters.replace("lu", "lv").replace("nu", "nv");
        int fullLen = rawInput.length();

        LinkedHashMap<String, Candidate> ordered = new LinkedHashMap<>();
        var wordsByJoined = vocabulary.byJoined();
        var wordsByFirstLetter = vocabulary.byFirst();

        // 1. Exact whole-word matches (full pinyin or exact initialism Jianpin)
        List<WordEntry> exactMatches = new ArrayList<>();
        addAllIfPresent(exactMatches, wordsByJoined.get(plainLetters));
        if (!uNormalizedLetters.equals(plainLetters)) {
            addAllIfPresent(exactMatches, wordsByJoined.get(uNormalizedLetters));
        }
        if (plainLetters.length() >= 2) {
            addAllIfPresent(exactMatches, vocabulary.byInitials().get(plainLetters));
        }
        // Token-by-token prefix match across exact token count (e.g. "hong'shi'd" -> "红石灯")
        if (tokens.size() >= 2 && !plainLetters.isEmpty()) {
            List<WordEntry> bucket = wordsByFirstLetter.getOrDefault(tokens.getFirst().text().charAt(0), List.of());
            for (WordEntry w : bucket) {
                if (w.syllables().length == tokens.size() && matchesTokenPrefixes(tokens, w.syllables())) {
                    exactMatches.add(w);
                }
            }
        }
        exactMatches.sort(this::compareWords);
        for (WordEntry w : exactMatches) {
            ordered.putIfAbsent(w.text(), new Candidate(w.text(), fullLen, true));
        }

        // 2. Whole-sentence smart composition across all tokens when 2+ syllables are typed
        if (tokens.size() >= 2) {
            String composed = composeWholeSentence(tokens, vocabulary);
            if (!composed.isEmpty() && !ordered.containsKey(composed)) {
                // Place whole-sentence candidate right at the front (or #2 if an exact dictionary phrase matched)
                if (ordered.isEmpty()) {
                    ordered.put(composed, new Candidate(composed, fullLen, true));
                } else {
                    LinkedHashMap<String, Candidate> reordered = new LinkedHashMap<>();
                    var it = ordered.entrySet().iterator();
                    var first = it.next();
                    reordered.put(first.getKey(), first.getValue());
                    reordered.put(composed, new Candidate(composed, fullLen, true));
                    while (it.hasNext()) {
                        var next = it.next();
                        reordered.put(next.getKey(), next.getValue());
                    }
                    ordered.clear();
                    ordered.putAll(reordered);
                }
            }
        }

        // 3. Prefix phrase matches when multi-token partial input is typed (e.g. "jia'fa'q" -> "加法器", "shi'j" -> "世界")
        if (tokens.size() >= 2 && plainLetters.length() >= 3 && ordered.size() < 8) {
            List<WordEntry> prefixWords = new ArrayList<>();
            List<WordEntry> bucket = wordsByFirstLetter.getOrDefault(plainLetters.charAt(0), List.of());
            for (WordEntry w : bucket) {
                if (w.joined().startsWith(plainLetters) && !ordered.containsKey(w.text())) {
                    prefixWords.add(w);
                }
            }
            prefixWords.sort(this::compareWords);
            for (int i = 0; i < Math.min(5, prefixWords.size()); i++) {
                WordEntry w = prefixWords.get(i);
                ordered.putIfAbsent(w.text(), new Candidate(w.text(), fullLen, true));
            }
        }

        // 4. Leading multi-syllable phrase matches for progressive step-by-step selection (分段选词)
        if (tokens.size() >= 2) {
            List<WordEntry> leading = new ArrayList<>();
            List<Integer> consumedByLeading = new ArrayList<>();
            List<WordEntry> bucket = wordsByFirstLetter.getOrDefault(tokens.getFirst().text().charAt(0), List.of());
            for (WordEntry w : bucket) {
                int span = w.syllables().length;
                if (span < 2 || span >= tokens.size()) continue;
                List<SyllableToken> subTokens = tokens.subList(0, span);
                if (matchesTokensExactOrPrefix(subTokens, w.syllables())) {
                    leading.add(w);
                    consumedByLeading.add(advancePastApostrophes(rawInput, subTokens.getLast().rawEnd()));
                }
            }
            // Sort by userBoost then span length desc then baseRank
            Integer[] order = new Integer[leading.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            Arrays.sort(order, (a, b) -> {
                WordEntry wa = leading.get(a), wb = leading.get(b);
                int lenCmp = Integer.compare(wb.syllables().length, wa.syllables().length);
                if (lenCmp != 0) return lenCmp;
                return compareWords(wa, wb);
            });
            for (int idx : order) {
                WordEntry w = leading.get(idx);
                ordered.putIfAbsent(w.text(), new Candidate(w.text(), consumedByLeading.get(idx), false));
                if (ordered.size() >= 18) break;
            }
        }

        // 5. Single-character candidates for the first syllable (exact + prefix fallback)
        SyllableToken firstTok = tokens.getFirst();
        int firstConsumed = advancePastApostrophes(rawInput, firstTok.rawEnd());
        List<String> firstChars = lookupCharsForToken(firstTok, vocabulary);
        for (String ch : firstChars) {
            ordered.putIfAbsent(ch, new Candidate(ch, firstConsumed, firstConsumed >= fullLen));
            if (ordered.size() >= 90) break;
        }

        // If user entered a single initial (e.g. "j"), also surface top 2-char phrases starting with that initial
        if (tokens.size() == 1 && !firstTok.exactSyllable() && firstTok.text().length() <= 2) {
            List<WordEntry> quickWords = new ArrayList<>();
            List<WordEntry> bucket = wordsByFirstLetter.getOrDefault(firstTok.text().charAt(0), List.of());
            for (WordEntry w : bucket) {
                if (w.syllables()[0].startsWith(firstTok.text())) {
                    quickWords.add(w);
                    if (quickWords.size() >= 8) break;
                }
            }
            quickWords.sort(this::compareWords);
            // Insert top 2 quick words right after top 3 single chars
            List<Candidate> snapshot = new ArrayList<>(ordered.values());
            ordered.clear();
            int insertPos = Math.min(3, snapshot.size());
            for (int i = 0; i < insertPos; i++) ordered.put(snapshot.get(i).text(), snapshot.get(i));
            for (int i = 0; i < Math.min(2, quickWords.size()); i++) {
                WordEntry w = quickWords.get(i);
                ordered.putIfAbsent(w.text(), new Candidate(w.text(), fullLen, true));
            }
            for (int i = insertPos; i < snapshot.size(); i++) ordered.putIfAbsent(snapshot.get(i).text(), snapshot.get(i));
        }

        return new QueryResult(preedit.toString(), List.copyOf(ordered.values()));
    }

    private String composeWholeSentence(List<SyllableToken> tokens, WordIndex vocabulary) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < tokens.size()) {
            WordEntry bestWord = null;
            int bestSpan = 0;
            List<WordEntry> bucket = vocabulary.byFirst().getOrDefault(tokens.get(i).text().charAt(0), List.of());
            for (WordEntry w : bucket) {
                int span = w.syllables().length;
                if (span < 2 || span < bestSpan || i + span > tokens.size()) continue;
                if (matchesTokensExactOrLastPrefix(tokens.subList(i, i + span), w.syllables(), i + span == tokens.size())
                    && (span > bestSpan || compareWords(w, bestWord) < 0)) {
                    bestWord = w;
                    bestSpan = span;
                }
            }
            if (bestWord != null) {
                sb.append(bestWord.text());
                i += bestSpan;
            } else {
                List<String> chars = lookupCharsForToken(tokens.get(i), vocabulary);
                if (chars.isEmpty()) return "";
                sb.append(chars.getFirst());
                i++;
            }
        }
        return sb.toString();
    }

    private List<String> lookupCharsForToken(SyllableToken tok, WordIndex vocabulary) {
        List<String> result = new ArrayList<>();
        List<String> exact = vocabulary.chars().get(tok.text());
        if (exact != null) {
            result.addAll(exact);
        }
        if (!tok.exactSyllable() || result.isEmpty()) {
            for (var entry : vocabulary.chars().entrySet()) {
                if (entry.getKey().startsWith(tok.text()) && !entry.getKey().equals(tok.text())) {
                    for (String c : entry.getValue()) {
                        if (!result.contains(c)) result.add(c);
                        if (result.size() >= 45) break;
                    }
                }
                if (result.size() >= 45) break;
            }
        }
        if (!userBoost.isEmpty() && result.size() > 1) {
            result.sort((a, b) -> Long.compare(userBoost.getOrDefault(b, 0L), userBoost.getOrDefault(a, 0L)));
        }
        return result;
    }

    private int compareWords(WordEntry a, WordEntry b) {
        long ba = userBoost.getOrDefault(a.text(), 0L);
        long bb = userBoost.getOrDefault(b.text(), 0L);
        if (ba != bb) return Long.compare(bb, ba);
        return Integer.compare(a.baseRank(), b.baseRank());
    }

    private static boolean matchesTokenPrefixes(List<SyllableToken> tokens, String[] wordSyllables) {
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i).text();
            String ws = wordSyllables[i];
            if (!ws.startsWith(t) && !(t.startsWith("lu") && ws.startsWith(t.replace("lu", "lv")))) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesTokensExactOrPrefix(List<SyllableToken> tokens, String[] wordSyllables) {
        for (int i = 0; i < tokens.size(); i++) {
            SyllableToken tok = tokens.get(i);
            String ws = wordSyllables[i];
            if (tok.exactSyllable()) {
                if (!ws.equals(tok.text()) && !(tok.text().equals("lu") && ws.equals("lv")) && !(tok.text().equals("nu") && ws.equals("nv"))) {
                    return false;
                }
            } else if (!ws.startsWith(tok.text())) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesTokensExactOrLastPrefix(List<SyllableToken> tokens, String[] wordSyllables, boolean isAtEnd) {
        for (int i = 0; i < tokens.size(); i++) {
            SyllableToken tok = tokens.get(i);
            String ws = wordSyllables[i];
            boolean allowPrefix = !tok.exactSyllable() || (isAtEnd && i == tokens.size() - 1);
            if (tok.exactSyllable() && !allowPrefix) {
                if (!ws.equals(tok.text()) && !(tok.text().equals("lu") && ws.equals("lv")) && !(tok.text().equals("nu") && ws.equals("nv"))) {
                    return false;
                }
            } else if (tok.exactSyllable()) {
                if (!ws.equals(tok.text()) && !ws.startsWith(tok.text())) return false;
            } else {
                if (!ws.startsWith(tok.text())) return false;
            }
        }
        return true;
    }

    private static int advancePastApostrophes(String raw, int idx) {
        while (idx < raw.length() && raw.charAt(idx) == '\'') idx++;
        return idx;
    }

    private static void addAllIfPresent(List<WordEntry> target, List<WordEntry> source) {
        if (source != null) target.addAll(source);
    }

    /**
     * Context-aware Chinese punctuation mapping when NOT composing Pinyin:
     * preserves Minecraft commands (/...), coordinates (63,120,-36), versions (1.21.1), and namespaces (minecraft:stone).
     */
    public static String mapSmartPunctuation(char c, String textBeforeCursor, boolean openDoubleQuote) {
        if (c == '/' && (textBeforeCursor == null || textBeforeCursor.isEmpty())) {
            return null; // Keep leading '/' for commands!
        }
        char prev = (textBeforeCursor != null && !textBeforeCursor.isEmpty())
            ? textBeforeCursor.charAt(textBeforeCursor.length() - 1)
            : 0;
        boolean afterAsciiAlnum = (prev >= '0' && prev <= '9')
            || (prev >= 'a' && prev <= 'z')
            || (prev >= 'A' && prev <= 'Z')
            || prev == '_' || prev == '-';
        if (afterAsciiAlnum && (c == '.' || c == ',' || c == ':' || c == ';' || c == '[' || c == ']')) {
            return null; // Preserve 1.21.1, 63,120,-36, minecraft:repeater[facing=north]
        }
        return switch (c) {
            case ',' -> "，";
            case '.' -> "。";
            case '?' -> "？";
            case '!' -> "！";
            case ';' -> "；";
            case ':' -> "：";
            case '(' -> "（";
            case ')' -> "）";
            case '\\' -> "、";
            case '"' -> openDoubleQuote ? "“" : "”";
            default -> null;
        };
    }
}

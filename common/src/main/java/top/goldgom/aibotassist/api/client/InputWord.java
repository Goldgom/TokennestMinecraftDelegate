package top.goldgom.aibotassist.api.client;

import com.ibm.icu.text.Transliterator;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** A candidate for the built-in IME, with apostrophe-separated, toneless syllables. */
public record InputWord(String text, String pinyin) {
    private static final Pattern READING = Pattern.compile("[a-z]+(?:'[a-z]+)*");
    private static final Pattern PART = Pattern.compile("\\p{sc=Han}+|[a-zA-Z0-9]");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final String[] DIGITS = {"ling","yi","er","san","si","wu","liu","qi","ba","jiu"};

    public InputWord {
        text = text.strip();
        pinyin = toneless(pinyin.strip());
        if (text.isEmpty() || text.codePoints().anyMatch(Character::isISOControl) || !READING.matcher(pinyin).matches()) {
            throw new IllegalArgumentException("Expected candidate text and apostrophe-separated pinyin");
        }
    }

    private static class Mandarin {
        static final Transliterator CONVERTER = Transliterator.getInstance("Han-Latin");
    }

    private static String toneless(String value) {
        String decomposed = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return MARKS.matcher(decomposed.replace("u\u0308", "v")).replaceAll("");
    }

    /** Keeps literal Latin letters and reads digits individually, leaving candidate display text intact. */
    public static Optional<InputWord> fromText(String text) {
        if (text.isBlank() || text.codePoints().anyMatch(Character::isISOControl)) return Optional.empty();
        var parts = PART.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC));
        var reading = new StringJoiner("'");
        while (parts.find()) {
            String part = parts.group();
            char first = part.charAt(0);
            if (first >= '0' && first <= '9') {
                reading.add(DIGITS[first - '0']);
            } else if (first < 128) {
                reading.add(part.toLowerCase(Locale.ROOT));
            } else {
                String latin;
                synchronized (Mandarin.CONVERTER) {
                    latin = Mandarin.CONVERTER.transliterate(part);
                }
                String syllables = toneless(latin).replace(' ', '\'');
                if (!READING.matcher(syllables).matches()) return Optional.empty();
                reading.add(syllables);
            }
        }
        return reading.length() == 0 ? Optional.empty() : Optional.of(new InputWord(text, reading.toString()));
    }
}

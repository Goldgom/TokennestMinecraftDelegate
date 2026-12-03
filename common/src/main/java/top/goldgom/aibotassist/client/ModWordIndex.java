package top.goldgom.aibotassist.client;

import java.util.*;
import top.goldgom.aibotassist.api.client.InputWord;

/** Supplement native IMEs with words published by the current mod pack. */
final class ModWordIndex {
    record Choices(String replace, List<String> words) {
        static final Choices NONE = new Choices("",List.of());
    }
    static volatile ModWordIndex current = new ModWordIndex(List.of());
    private final NavigableSet<String> chinese = new TreeSet<>();

    ModWordIndex(Collection<InputWord> words) {
        for (var word : words) chinese.add(word.text());
    }

    Choices suggestions(String text, int cursor, boolean nativeComposing, boolean hasSelection) {
        if (nativeComposing || hasSelection) return Choices.NONE;
        if (cursor<1 || cursor>text.length() || text.startsWith("/")) return Choices.NONE;
        int start=cursor;
        while(start>0 && cursor-start<24) {
            int cp=text.codePointBefore(start);
            if (Character.UnicodeScript.of(cp)!=Character.UnicodeScript.HAN) break;
            start-=Character.charCount(cp);
        }
        while(start<cursor) {
            String prefix=text.substring(start,cursor);
            var matches=new ArrayList<String>(4);
            for (var word:chinese.tailSet(prefix,true)) {
                if (!word.startsWith(prefix)) break;
                if (!word.equals(prefix)) matches.add(word);
                if (matches.size()==4) break;
            }
            if(!matches.isEmpty()) return new Choices(prefix,List.copyOf(matches));
            start+=Character.charCount(text.codePointAt(start));
        }
        return Choices.NONE;
    }
}

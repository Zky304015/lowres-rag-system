package com.lowres.rag.service.index;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

final class TextTokenizer {
    private TextTokenizer() {
    }

    static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        String normalized = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC)
                .toLowerCase();
        String previousCharacter = null;
        int[] codePoints = normalized.codePoints().toArray();
        for (int codePoint : codePoints) {
            if (isCharacterToken(codePoint)) {
                flush(word, tokens);
                String current = new String(Character.toChars(codePoint));
                tokens.add(current);
                if (previousCharacter != null) {
                    tokens.add(previousCharacter + current);
                }
                previousCharacter = current;
            } else if (Character.isLetterOrDigit(codePoint)) {
                word.appendCodePoint(codePoint);
                previousCharacter = null;
            } else {
                flush(word, tokens);
                previousCharacter = null;
            }
        }
        flush(word, tokens);
        return tokens;
    }

    private static boolean isCharacterToken(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL
                || script == Character.UnicodeScript.THAI
                || script == Character.UnicodeScript.LAO
                || script == Character.UnicodeScript.KHMER
                || script == Character.UnicodeScript.MYANMAR
                || script == Character.UnicodeScript.TIBETAN;
    }

    private static void flush(StringBuilder word, List<String> tokens) {
        if (!word.isEmpty()) {
            tokens.add(word.toString());
            word.setLength(0);
        }
    }
}

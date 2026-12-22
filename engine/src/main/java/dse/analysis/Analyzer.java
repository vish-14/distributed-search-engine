package dse.analysis;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns text into terms. Documents and queries must both go through this class: if they
 * were split differently, a query term could never match the indexed one.
 *
 * <p>Rules: Unicode NFC, lower case, split on anything that is not a letter, digit or
 * combining mark. No stemming and no stop words. A term's position is its list index.
 */
public final class Analyzer {
    /** Longer runs are nearly always junk (base64, URLs), so they are cut to this size. */
    static final int MAX_TERM_LENGTH = 100;

    public List<String> analyze(String text) {
        String s = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        List<String> terms = new ArrayList<>();
        int start = -1;
        for (int i = 0; i < s.length(); ) {
            int codePoint = s.codePointAt(i);
            if (isTermCharacter(codePoint)) {
                if (start < 0) start = i;
            } else if (start >= 0) {
                terms.add(cut(s, start, i));
                start = -1;
            }
            i += Character.charCount(codePoint);
        }
        if (start >= 0) terms.add(cut(s, start, s.length()));
        return terms;
    }

    private static boolean isTermCharacter(int codePoint) {
        if (Character.isLetterOrDigit(codePoint)) return true;
        // Vowel signs in scripts such as Devanagari are marks, not letters.
        int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
    }

    private static String cut(String s, int start, int end) {
        if (end - start <= MAX_TERM_LENGTH) return s.substring(start, end);
        int cut = start + MAX_TERM_LENGTH;
        if (Character.isHighSurrogate(s.charAt(cut - 1))) cut--;  // never split a pair
        return s.substring(start, cut);
    }
}

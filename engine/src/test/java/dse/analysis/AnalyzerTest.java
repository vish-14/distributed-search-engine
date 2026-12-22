package dse.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class AnalyzerTest {
    private final Analyzer analyzer = new Analyzer();

    @Test void lowerCasesAndSplitsOnPunctuation() {
        assertEquals(List.of("fast", "key", "value", "store", "2"), analyzer.analyze("Fast, key-value STORE (2)!"));
    }

    @Test void textWithoutLettersOrDigitsGivesNothing() {
        assertEquals(List.of(), analyzer.analyze(" -- !? "));
        assertEquals(List.of(), analyzer.analyze(""));
    }

    @Test void composedAndDecomposedAccentsGiveTheSameTerm() {
        assertEquals(analyzer.analyze("caf\u00e9"), analyzer.analyze("cafe\u0301"));
    }

    @Test void keepsVowelSignsInsideWords() {
        assertEquals(List.of("हिन्दी"), analyzer.analyze("हिन्दी"));
    }

    @Test void cutsVeryLongRuns() {
        assertEquals(List.of("a".repeat(Analyzer.MAX_TERM_LENGTH), "b"), analyzer.analyze("a".repeat(5000) + " b"));
    }
}

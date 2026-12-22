package dse.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dse.query.Query.And;
import dse.query.Query.Or;
import dse.query.Query.Phrase;
import dse.query.Query.Term;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QueryParserTest {
    private static final Query A = new Term("a");
    private static final Query B = new Term("b");
    private static final Query C = new Term("c");

    @Test void adjacentWordsMeanOr() {
        assertEquals(new Or(List.of(A, B)), QueryParser.parse("a b"));
        assertEquals(new Or(List.of(A, B)), QueryParser.parse("a OR b"));
    }

    @Test void andBindsTighterThanOr() {
        assertEquals(new Or(List.of(A, new And(List.of(B, C)))), QueryParser.parse("a OR b AND c"));
        assertEquals(new And(List.of(new Or(List.of(A, B)), C)), QueryParser.parse("(a OR b) AND c"));
    }

    @Test void quotesAndHyphensGivePhrases() {
        assertEquals(new Phrase(List.of("new", "york")), QueryParser.parse("\"New York\""));
        assertEquals(new Phrase(List.of("e", "mail")), QueryParser.parse("e-mail"));
        assertEquals(A, QueryParser.parse("\"a\""));
    }

    @Test void lowerCaseOperatorsAreWords() {
        assertEquals(new Or(List.of(A, new Term("and"), B)), QueryParser.parse("a and b"));
    }

    @Test void punctuationIsIgnored() {
        assertEquals(new Or(List.of(A, B)), QueryParser.parse("a & b"));
        assertEquals(new Or(List.of()), QueryParser.parse("&"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "AND a", "a AND", "a OR", "(a", "a)", "()", "\"a", "a AND OR b"})
    void malformedQueriesAreRejected(String text) {
        assertThrows(IllegalArgumentException.class, () -> QueryParser.parse(text));
    }

    @Test void deepNestingWithinTheLengthLimitDoesNotOverflowTheStack() {
        int depth = QueryParser.MAX_LENGTH / 2 - 1;
        assertEquals(A, QueryParser.parse("(".repeat(depth) + "a" + ")".repeat(depth)));
    }
}

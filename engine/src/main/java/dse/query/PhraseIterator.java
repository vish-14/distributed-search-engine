package dse.query;

import java.util.Arrays;
import java.util.List;

/**
 * Matches documents where the terms appear next to each other in order. First intersects the
 * terms, then checks positions, because positions cost far more to read than document numbers.
 */
final class PhraseIterator implements ScoredIterator {
    private final List<TermIterator> terms;  // in phrase order
    private final Intersection intersection;

    PhraseIterator(List<TermIterator> terms) {
        this.terms = terms;
        this.intersection = new Intersection(terms);
    }

    @Override public int doc() {
        return intersection.doc();
    }

    @Override public int next() {
        return skipToPhrase(intersection.next());
    }

    @Override public int advance(int target) {
        if (doc() >= target) return doc();
        return skipToPhrase(intersection.advance(target));
    }

    private int skipToPhrase(int doc) {
        while (doc != NO_MORE_DOCS && !phraseInCurrentDoc()) doc = intersection.next();
        return doc;
    }

    private boolean phraseInCurrentDoc() {
        // Possible start positions. Each further term removes the starts it does not support.
        int[] starts = terms.get(0).positions();
        int count = starts.length;
        for (int offset = 1; offset < terms.size() && count > 0; offset++) {
            int[] positions = terms.get(offset).positions();
            int kept = 0;
            for (int i = 0; i < count; i++) {
                if (Arrays.binarySearch(positions, starts[i] + offset) >= 0) starts[kept++] = starts[i];
            }
            count = kept;
        }
        return count > 0;
    }

    /** A phrase scores as the sum of its terms; the positions only filter. */
    @Override public double score() {
        double sum = 0;
        for (TermIterator term : terms) sum += term.score();
        return sum;
    }

    @Override public double maxScore() {
        double sum = 0;
        for (TermIterator term : terms) sum += term.maxScore();
        return sum;
    }

    @Override public long cost() {
        return intersection.cost();
    }
}

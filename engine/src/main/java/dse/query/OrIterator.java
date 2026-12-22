package dse.query;

import java.util.List;

/**
 * Matches documents that match any child. The score is the sum over the children that match.
 * Used inside larger queries; {@link MaxScoreIterator} handles an OR at the top.
 * Finds the minimum with a plain loop: queries have few terms, so a heap would not pay off.
 */
final class OrIterator implements ScoredIterator {
    private final ScoredIterator[] children;
    private int doc = -1;

    OrIterator(List<ScoredIterator> children) {
        this.children = children.toArray(ScoredIterator[]::new);
    }

    @Override public int doc() {
        return doc;
    }

    @Override public int next() {
        return doc == NO_MORE_DOCS ? doc : advance(doc + 1);
    }

    @Override public int advance(int target) {
        if (doc >= target) return doc;
        int min = NO_MORE_DOCS;
        for (ScoredIterator child : children) min = Math.min(min, child.advance(target));
        return doc = min;
    }

    @Override public double score() {
        double sum = 0;
        for (ScoredIterator child : children) {
            if (child.doc() == doc) sum += child.score();
        }
        return sum;
    }

    @Override public double maxScore() {
        double sum = 0;
        for (ScoredIterator child : children) sum += child.maxScore();
        return sum;
    }

    @Override public long cost() {
        long sum = 0;
        for (ScoredIterator child : children) sum += child.cost();
        return sum;
    }
}

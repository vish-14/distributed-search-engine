package dse.query;

import java.util.List;

/** Matches documents that match every child. The score is the sum of the children's. */
final class AndIterator implements ScoredIterator {
    private final List<ScoredIterator> children;
    private final Intersection intersection;

    AndIterator(List<ScoredIterator> children) {
        this.children = children;
        this.intersection = new Intersection(children);
    }

    @Override public double score() {
        double sum = 0;
        for (ScoredIterator child : children) sum += child.score();
        return sum;
    }

    @Override public int doc() {
        return intersection.doc();
    }

    @Override public int next() {
        return intersection.next();
    }

    @Override public int advance(int target) {
        return intersection.advance(target);
    }

    @Override public double maxScore() {
        double sum = 0;
        for (ScoredIterator child : children) sum += child.maxScore();
        return sum;
    }

    @Override public long cost() {
        return intersection.cost();
    }
}

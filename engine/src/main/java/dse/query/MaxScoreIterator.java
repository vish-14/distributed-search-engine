package dse.query;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * OR for top-k search that skips documents which cannot reach the top k (the MaxScore algorithm).
 *
 * <p>Each child has an upper bound on its score. Sort the children by that bound. Once k results
 * are found, a new document must beat the worst of them, {@code minScore}. If the bounds of the
 * first few children add up to no more than that, a document matching only those children can
 * never qualify. So candidates come from the other, "essential" children, and the first few are
 * only looked up for those candidates. In practice the long lists of common words are the ones
 * that stop being read in full.
 */
final class MaxScoreIterator implements ScoredIterator {
    /** Covers rounding, because bounds and scores are added up in different orders. */
    private static final double ROUNDING = 1 + 1e-9;

    private final ScoredIterator[] children;   // in query order
    private final int[] byBound;               // indexes into children, smallest bound first
    private final double[] boundSums;          // boundSums[i]: sum of the i smallest bounds
    private final double[] parts;              // score of each child for the current document
    private int firstEssential;                // position in byBound
    private double minScore = Double.NEGATIVE_INFINITY;
    private int doc = -1;
    private double score;

    MaxScoreIterator(List<ScoredIterator> children) {
        this.children = children.toArray(ScoredIterator[]::new);
        int n = this.children.length;
        parts = new double[n];
        Integer[] order = new Integer[n];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, Comparator.comparingDouble(i -> this.children[i].maxScore()));
        byBound = Arrays.stream(order).mapToInt(Integer::intValue).toArray();
        boundSums = new double[n + 1];
        for (int i = 0; i < n; i++) {
            boundSums[i + 1] = boundSums[i] + this.children[byBound[i]].maxScore() * ROUNDING;
        }
    }

    /**
     * From now on, documents scoring minScore or less may be left out. Equal scores may go too:
     * ties are won by the smaller document number, and those come first.
     */
    void setMinScore(double newMinScore) {
        minScore = newMinScore;
        while (firstEssential < children.length && boundSums[firstEssential + 1] <= minScore) firstEssential++;
    }

    /** False if some matching documents may have been skipped. */
    boolean visitedAllMatches() {
        return firstEssential == 0;
    }

    @Override public int doc() {
        return doc;
    }

    @Override public int next() {
        return doc == NO_MORE_DOCS ? doc : advance(doc + 1);
    }

    @Override public int advance(int target) {
        if (doc >= target) return doc;
        while (true) {
            int candidate = NO_MORE_DOCS;
            for (int i = firstEssential; i < byBound.length; i++) {
                candidate = Math.min(candidate, children[byBound[i]].advance(target));
            }
            if (candidate == NO_MORE_DOCS || canQualify(candidate)) return doc = candidate;
            target = candidate + 1;
        }
    }

    /** Scores the candidate, and gives up as soon as even the best case is too low. */
    private boolean canQualify(int candidate) {
        double sum = 0;
        for (int i = byBound.length - 1; i >= 0; i--) {
            if (i < firstEssential) {
                if (sum + boundSums[i + 1] <= minScore) return false;
                children[byBound[i]].advance(candidate);
            }
            ScoredIterator child = children[byBound[i]];
            sum += parts[byBound[i]] = child.doc() == candidate ? child.score() : 0;
        }
        // Add up again in query order, so the result has the same bits however it was found.
        score = 0;
        for (double part : parts) score += part;
        return true;
    }

    @Override public double score() {
        return score;
    }

    @Override public double maxScore() {
        return boundSums[children.length];
    }

    @Override public long cost() {
        long sum = 0;
        for (ScoredIterator child : children) sum += child.cost();
        return sum;
    }
}

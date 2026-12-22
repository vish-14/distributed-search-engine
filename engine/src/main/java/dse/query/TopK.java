package dse.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Keeps the k best of n scored documents in a min-heap of size k: O(n log k) time, O(k) space.
 *
 * <p>It is a min-heap because the only entry we ever need fast is the worst one kept, which is
 * the one a new document has to beat. Ties go to the smaller document number.
 */
final class TopK {
    record Entry(int doc, double score) {}

    private final int k;
    private final int[] docs;
    private final double[] scores;
    private int size;

    TopK(int k) {
        if (k < 1) throw new IllegalArgumentException("k must be at least 1");
        this.k = k;
        this.docs = new int[k];
        this.scores = new double[k];
    }

    void offer(int doc, double score) {
        // TODO: add while there is room, otherwise replace the worst entry if the new one beats it.
        throw new UnsupportedOperationException("TODO");
    }

    /** The score a new document has to beat, or minus infinity while there is still room. */
    double minScore() {
        return size < k ? Double.NEGATIVE_INFINITY : scores[0];
    }

    /** Empties the heap and returns the entries, best first. */
    List<Entry> drain() {
        List<Entry> out = new ArrayList<>(size);
        while (size > 0) {
            out.add(new Entry(docs[0], scores[0]));
            size--;
            swap(0, size);
            siftDown(0);
        }
        Collections.reverse(out);
        return out;
    }

    /** True if slot a must leave the heap before slot b. */
    private boolean worse(int a, int b) {
        // TODO: lower score is worse; on a tie the larger document number is worse.
        throw new UnsupportedOperationException("TODO");
    }

    private void siftUp(int i) {
        // TODO: swap with the parent, at (i - 1) / 2, while this entry is worse.
        throw new UnsupportedOperationException("TODO");
    }

    private void siftDown(int i) {
        // TODO: swap with the worse child, at 2i + 1 or 2i + 2, until neither child is worse.
        throw new UnsupportedOperationException("TODO");
    }

    private void swap(int a, int b) {
        int doc = docs[a];
        docs[a] = docs[b];
        docs[b] = doc;
        double score = scores[a];
        scores[a] = scores[b];
        scores[b] = score;
    }
}

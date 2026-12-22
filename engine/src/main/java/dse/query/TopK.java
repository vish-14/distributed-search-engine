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
        if (size < k) {
            docs[size] = doc;
            scores[size] = score;
            siftUp(size++);
        } else if (score > scores[0] || (score == scores[0] && doc < docs[0])) {
            docs[0] = doc;
            scores[0] = score;
            siftDown(0);
        }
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
        if (scores[a] != scores[b]) return scores[a] < scores[b];
        return docs[a] > docs[b];
    }

    private void siftUp(int i) {
        while (i > 0) {
            int parent = (i - 1) / 2;
            if (!worse(i, parent)) return;
            swap(i, parent);
            i = parent;
        }
    }

    private void siftDown(int i) {
        while (true) {
            int worst = i;
            int left = 2 * i + 1;
            int right = left + 1;
            if (left < size && worse(left, worst)) worst = left;
            if (right < size && worse(right, worst)) worst = right;
            if (worst == i) return;
            swap(i, worst);
            i = worst;
        }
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

package dse.query;

import dse.index.DocIterator;
import java.util.Comparator;
import java.util.List;

/**
 * Walks the documents present in every input, by leapfrogging.
 *
 * <p>The rarest list proposes a document and the others advance to it. If one lands further on,
 * its document becomes the new proposal. The number of steps depends on the rarest list, and
 * advance() can use skip pointers to jump over most of the long ones.
 */
final class Intersection implements DocIterator {
    private final DocIterator[] inputs;  // rarest first
    private int doc = -1;

    Intersection(List<? extends DocIterator> inputs) {
        if (inputs.isEmpty()) throw new IllegalArgumentException("nothing to intersect");
        this.inputs = inputs.stream()
                .sorted(Comparator.comparingLong(DocIterator::cost))
                .toArray(DocIterator[]::new);
    }

    @Override public int doc() {
        return doc;
    }

    @Override public int next() {
        if (doc == NO_MORE_DOCS) return doc;
        return doc = firstCommonFrom(inputs[0].next());
    }

    @Override public int advance(int target) {
        if (doc >= target) return doc;
        return doc = firstCommonFrom(inputs[0].advance(target));
    }

    /** Smallest document >= candidate that every input contains. */
    private int firstCommonFrom(int candidate) {
        int i = 1;
        while (i < inputs.length && candidate != NO_MORE_DOCS) {
            int found = inputs[i].advance(candidate);
            if (found == candidate) {
                i++;
            } else {
                candidate = inputs[0].advance(found);
                i = 1;
            }
        }
        return candidate;
    }

    @Override public long cost() {
        return inputs[0].cost();
    }
}

package dse.storage;

import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;

/**
 * Merges k sorted iterators into one: O(n log k) time while holding only k items in memory, so
 * the inputs can be far larger than the heap. Equal items come out in the order of their inputs.
 */
final class KWayMerge<T> implements Iterator<T> {
    private record Head<T>(T item, int source) {}

    private final List<? extends Iterator<T>> sources;
    private final PriorityQueue<Head<T>> heads;

    KWayMerge(List<? extends Iterator<T>> sources, Comparator<? super T> order) {
        this.sources = sources;
        Comparator<Head<T>> byItem = (a, b) -> order.compare(a.item(), b.item());
        this.heads = new PriorityQueue<>(byItem.thenComparingInt(Head::source));
        for (int source = 0; source < sources.size(); source++) pull(source);
    }

    /** Puts the next item of a source, if it has one, on the heap. */
    private void pull(int source) {
        // TODO: put the next item of this source, if any, on the heap.
        throw new UnsupportedOperationException("TODO");
    }

    @Override public boolean hasNext() {
        return !heads.isEmpty();
    }

    @Override public T next() {
        // TODO: take the smallest head, refill from the source it came from, return it.
        throw new UnsupportedOperationException("TODO");
    }
}

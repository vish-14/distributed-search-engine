package dse.index;

/** Walks document numbers in increasing order. Every posting list and query node is one of these. */
public interface DocIterator {
    int NO_MORE_DOCS = Integer.MAX_VALUE;

    /** Current document, -1 before the first call to next/advance, NO_MORE_DOCS at the end. */
    int doc();

    int next();

    /** Moves to the first document >= target. Does nothing if already there. */
    int advance(int target);

    /** Upper estimate of how many documents this will visit. Used to order intersections. */
    long cost();
}

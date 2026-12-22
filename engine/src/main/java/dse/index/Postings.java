package dse.index;

/** The posting list of one term. */
public interface Postings extends DocIterator {
    /** Occurrences of the term in the current document. */
    int freq();

    /** Positions of the term in the current document, ascending. */
    int[] positions();
}

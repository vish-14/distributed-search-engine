package dse.storage;

import dse.query.Searcher.Leaf;
import java.util.BitSet;

/**
 * A segment as of one commit: its immutable files plus the documents deleted so far. Deleting
 * more makes a new Segment around the same reader, so running searches never see a change.
 *
 * @param deletesFile name of the file holding {@code deleted}, or null if nothing is deleted
 */
record Segment(SegmentReader reader, BitSet deleted, String deletesFile) {
    int liveDocs() {
        return reader.docCount() - deleted.cardinality();
    }

    Leaf leaf() {
        return new Leaf(reader, deleted);
    }
}

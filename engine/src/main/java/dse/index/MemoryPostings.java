package dse.index;

import java.util.Arrays;

/** Growable posting list. Positions of all documents sit in one array to avoid an object per document. */
final class MemoryPostings {
    int[] docs = new int[2];
    int[] freqs = new int[2];
    int[] positions = new int[2];
    int docCount;
    int positionCount;

    /** Documents must be added in increasing order, and positions in increasing order within one. */
    void add(int doc, int position) {
        if (docCount == 0 || docs[docCount - 1] != doc) {
            if (docCount == docs.length) {
                docs = Arrays.copyOf(docs, docCount * 2);
                freqs = Arrays.copyOf(freqs, docCount * 2);
            }
            docs[docCount++] = doc;
        }
        freqs[docCount - 1]++;
        if (positionCount == positions.length) positions = Arrays.copyOf(positions, positionCount * 2);
        positions[positionCount++] = position;
    }

    long arrayBytes() {
        return 4L * (docs.length + freqs.length + positions.length);
    }

    Postings iterator() {
        return new Postings() {
            private int index = -1;
            private int positionStart;  // where the current document's positions begin

            @Override public int doc() {
                if (index < 0) return -1;
                return index < docCount ? docs[index] : NO_MORE_DOCS;
            }

            @Override public int next() {
                if (index >= 0 && index < docCount) positionStart += freqs[index];
                if (index < docCount) index++;
                return doc();
            }

            @Override public int advance(int target) {
                while (doc() < target) next();
                return doc();
            }

            @Override public int freq() {
                return freqs[index];
            }

            @Override public int[] positions() {
                return Arrays.copyOfRange(positions, positionStart, positionStart + freqs[index]);
            }

            @Override public long cost() {
                return docCount;
            }
        };
    }
}

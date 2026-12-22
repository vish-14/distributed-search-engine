package dse.storage;

import dse.index.DocIterator;
import dse.index.Postings;
import dse.storage.SegmentReader.TermInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/** Combines several segments into one and leaves deleted documents out. */
final class SegmentMerger {
    private record Entry(TermInfo info, int segment) {}

    private SegmentMerger() {}

    /**
     * Writes the merged segment.
     *
     * @return newDocs[segment][oldDoc]: the new document number, or -1 if it was dropped
     */
    static int[][] merge(List<Segment> segments, Path directory, String name) throws IOException {
        int[][] newDocs = new int[segments.size()][];
        try (SegmentWriter out = new SegmentWriter(directory, name)) {
            // Documents keep their order: all of segment 0, then all of segment 1, and so on.
            int nextDoc = 0;
            for (int s = 0; s < segments.size(); s++) {
                SegmentReader reader = segments.get(s).reader();
                newDocs[s] = new int[reader.docCount()];
                for (int doc = 0; doc < reader.docCount(); doc++) {
                    if (segments.get(s).deleted().get(doc)) {
                        newDocs[s][doc] = -1;
                    } else {
                        newDocs[s][doc] = nextDoc++;
                        out.addDocument(reader.storedDoc(doc), reader.docLength(doc));
                    }
                }
            }

            // Equal terms arrive in segment order, so the new document numbers only ever go up.
            KWayMerge<Entry> entries = new KWayMerge<>(termIterators(segments),
                    Comparator.comparing(e -> e.info().term()));
            String current = null;
            while (entries.hasNext()) {
                Entry entry = entries.next();
                if (!entry.info().term().equals(current)) {
                    if (current != null) out.endTerm();
                    current = entry.info().term();
                    out.startTerm(current);
                }
                Postings p = segments.get(entry.segment()).reader().postings(entry.info());
                int[] renumber = newDocs[entry.segment()];
                while (p.next() != DocIterator.NO_MORE_DOCS) {
                    if (renumber[p.doc()] >= 0) out.addPosting(renumber[p.doc()], p.positions());
                }
            }
            if (current != null) out.endTerm();
            out.finish();
        }
        return newDocs;
    }

    private static List<Iterator<Entry>> termIterators(List<Segment> segments) {
        List<Iterator<Entry>> out = new ArrayList<>();
        for (int s = 0; s < segments.size(); s++) {
            int segment = s;
            Iterator<TermInfo> terms = segments.get(s).reader().terms();
            out.add(new Iterator<>() {
                @Override public boolean hasNext() {
                    return terms.hasNext();
                }

                @Override public Entry next() {
                    return new Entry(terms.next(), segment);
                }
            });
        }
        return out;
    }
}

package dse.index;

import dse.analysis.Analyzer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Inverted index in memory. It is a complete index on its own, and also the write buffer that
 * becomes a segment once it reaches the memory limit. Not thread-safe.
 */
public final class InMemoryIndex implements LeafIndex {
    /** Rough cost of a new term: map entry, String, MemoryPostings and three array headers. */
    private static final int BYTES_PER_TERM = 200;
    private static final int BYTES_PER_DOC = 120;

    private final Analyzer analyzer = new Analyzer();
    private final Map<String, MemoryPostings> terms = new HashMap<>();
    private final List<StoredDoc> storedDocs = new ArrayList<>();
    private int[] docLengths = new int[16];
    private long totalLength;
    private long estimatedBytes;

    public void add(Document document) {
        String idTerm = LeafIndex.idTerm(document.id());
        if (terms.containsKey(idTerm)) {
            throw new IllegalArgumentException("already in this index: " + document.id());
        }
        int doc = storedDocs.size();
        StoredDoc stored = StoredDoc.of(document);
        storedDocs.add(stored);
        estimatedBytes += BYTES_PER_DOC
                + 2L * (stored.id().length() + stored.title().length() + stored.snippet().length());

        List<String> tokens = analyzer.analyze(document.title() + " \n " + document.body());
        for (int position = 0; position < tokens.size(); position++) {
            addPosting(tokens.get(position), doc, position);
        }
        addPosting(idTerm, doc, 0);

        if (doc == docLengths.length) docLengths = Arrays.copyOf(docLengths, doc * 2);
        docLengths[doc] = tokens.size();
        totalLength += tokens.size();
    }

    private void addPosting(String term, int doc, int position) {
        MemoryPostings postings = terms.get(term);
        if (postings == null) {
            postings = new MemoryPostings();
            terms.put(term, postings);
            estimatedBytes += BYTES_PER_TERM + 2L * term.length() + postings.arrayBytes();
        }
        long before = postings.arrayBytes();
        postings.add(doc, position);
        estimatedBytes += postings.arrayBytes() - before;
    }

    public boolean contains(String id) {
        return terms.containsKey(LeafIndex.idTerm(id));
    }

    /** Estimated heap use, compared with the memory limit to decide when to write a segment. */
    public long estimatedBytes() {
        return estimatedBytes;
    }

    /** All terms, including hidden id terms, in the order segments store them. */
    public List<String> sortedTerms() {
        List<String> sorted = new ArrayList<>(terms.keySet());
        sorted.sort(null);
        return sorted;
    }

    @Override public int docCount() {
        return storedDocs.size();
    }

    @Override public long totalLength() {
        return totalLength;
    }

    @Override public int docLength(int doc) {
        return docLengths[doc];
    }

    @Override public int docFreq(String term) {
        MemoryPostings postings = terms.get(term);
        return postings == null ? 0 : postings.docCount;
    }

    @Override public Postings postings(String term) {
        MemoryPostings postings = terms.get(term);
        return postings == null ? null : postings.iterator();
    }

    @Override public StoredDoc storedDoc(int doc) {
        return storedDocs.get(doc);
    }
}

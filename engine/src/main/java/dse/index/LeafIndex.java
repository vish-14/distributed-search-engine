package dse.index;

/** One searchable piece of the index: the in-memory index or one on-disk segment. */
public interface LeafIndex {
    /** Documents are numbered 0..docCount-1. Includes deleted ones that are not merged away yet. */
    int docCount();

    /** Sum of all document lengths, in terms. */
    long totalLength();

    int docLength(int doc);

    /** Number of documents containing the term, 0 if it is unknown. */
    int docFreq(String term);

    /** Posting list of the term, or null if it is unknown. */
    Postings postings(String term);

    StoredDoc storedDoc(int doc);

    /**
     * Each document also gets one hidden term holding its id, so finding a document by id is a
     * normal dictionary lookup. The analyzer never emits U+0000, so no query can reach it.
     */
    static String idTerm(String id) {
        return "\u0000" + id;
    }
}

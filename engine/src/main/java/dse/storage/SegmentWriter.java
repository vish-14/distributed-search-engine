package dse.storage;

import dse.index.DocIterator;
import dse.index.InMemoryIndex;
import dse.index.Postings;
import dse.index.StoredDoc;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Writes one immutable segment. Used both when the memory buffer is full and when merging.
 * Call addDocument for every document, then startTerm/addPosting/endTerm for every term in
 * String order, then finish. The byte layout is described in docs/DESIGN.md.
 */
final class SegmentWriter implements Closeable {
    /** Postings per block. Blocks are the unit of decoding and of skipping. */
    static final int BLOCK_SIZE = 128;
    /** Terms per dictionary block. Only the first term of each block is kept in memory. */
    static final int TERMS_PER_BLOCK = 64;

    private final SegmentFile.Writer dictionary;
    private final SegmentFile.Writer postings;
    private final SegmentFile.Writer positions;
    private final SegmentFile.Writer documents;

    private final ByteWriter scratch = new ByteWriter();
    private final ByteWriter documentTable = new ByteWriter();
    private final ByteWriter sparseIndex = new ByteWriter();
    private int docCount;
    private long totalLength;
    private int termCount;
    private byte[] previousTerm = new byte[0];

    // State of the term being written.
    private String term;
    private int docFreq;
    private int lastDoc;
    private int lastDocOfPreviousBlock;
    private int blockStart;           // where the open block begins in termPostings
    private int blockPositionStart;   // where its positions begin in termPositions
    private final ByteWriter termPostings = new ByteWriter();
    private final ByteWriter termPositions = new ByteWriter();
    private final ByteWriter skipTable = new ByteWriter();

    SegmentWriter(Path directory, String name) throws IOException {
        dictionary = new SegmentFile.Writer(directory.resolve(name + SegmentFile.DICTIONARY));
        postings = new SegmentFile.Writer(directory.resolve(name + SegmentFile.POSTINGS));
        positions = new SegmentFile.Writer(directory.resolve(name + SegmentFile.POSITIONS));
        documents = new SegmentFile.Writer(directory.resolve(name + SegmentFile.DOCUMENTS));
    }

    /** Writes a whole in-memory index as one segment. */
    static void write(InMemoryIndex index, Path directory, String name) throws IOException {
        try (SegmentWriter out = new SegmentWriter(directory, name)) {
            for (int doc = 0; doc < index.docCount(); doc++) {
                out.addDocument(index.storedDoc(doc), index.docLength(doc));
            }
            for (String term : index.sortedTerms()) {
                out.startTerm(term);
                Postings p = index.postings(term);
                while (p.next() != DocIterator.NO_MORE_DOCS) out.addPosting(p.doc(), p.positions());
                out.endTerm();
            }
            out.finish();
        }
    }

    void addDocument(StoredDoc doc, int length) throws IOException {
        scratch.clear();
        scratch.writeString(doc.id());
        scratch.writeString(doc.title());
        scratch.writeString(doc.snippet());
        documents.write(scratch);
        documentTable.writeVarint(scratch.size());
        documentTable.writeVarint(length);
        docCount++;
        totalLength += length;
    }

    void startTerm(String newTerm) {
        term = newTerm;
        docFreq = 0;
        lastDoc = -1;
        lastDocOfPreviousBlock = -1;
        blockStart = 0;
        blockPositionStart = 0;
        termPostings.clear();
        termPositions.clear();
        skipTable.clear();
    }

    void addPosting(int doc, int[] docPositions) {
        if (docFreq > 0 && docFreq % BLOCK_SIZE == 0) closeBlock();
        // Document numbers are stored as gaps: small numbers, so most take a single byte.
        termPostings.writeVarint(doc - lastDoc);
        termPostings.writeVarint(docPositions.length);
        int previous = 0;
        for (int position : docPositions) {
            termPositions.writeVarint(position - previous);
            previous = position;
        }
        lastDoc = doc;
        docFreq++;
    }

    /** Adds a skip entry: enough to jump over the block without decoding it. */
    private void closeBlock() {
        skipTable.writeVarint(lastDoc - lastDocOfPreviousBlock);
        skipTable.writeVarint(termPostings.size() - blockStart);
        skipTable.writeVarint(termPositions.size() - blockPositionStart);
        lastDocOfPreviousBlock = lastDoc;
        blockStart = termPostings.size();
        blockPositionStart = termPositions.size();
    }

    void endTerm() throws IOException {
        if (docFreq == 0) return;  // a merge dropped every document that had this term
        // With a single block there is nothing to skip, and most terms are that short.
        if (docFreq > BLOCK_SIZE) closeBlock();
        else skipTable.clear();
        writeDictionaryEntry();
        postings.write(skipTable);
        postings.write(termPostings);
        positions.write(termPositions);
        termCount++;
    }

    private void writeDictionaryEntry() throws IOException {
        scratch.clear();
        byte[] utf8 = term.getBytes(StandardCharsets.UTF_8);
        int shared = 0;
        if (termCount % TERMS_PER_BLOCK == 0) {
            sparseIndex.writeString(term);
            sparseIndex.writeVarint(dictionary.position());
            scratch.writeVarint(postings.position());
            scratch.writeVarint(positions.position());
        } else {
            // Neighbours in sorted order start alike, so store only the part that differs.
            int limit = Math.min(utf8.length, previousTerm.length);
            while (shared < limit && utf8[shared] == previousTerm[shared]) shared++;
        }
        scratch.writeVarint(shared);
        scratch.writeVarint(utf8.length - shared);
        scratch.writeBytes(utf8, shared, utf8.length - shared);
        scratch.writeVarint(docFreq);
        scratch.writeVarint(skipTable.size() + termPostings.size());
        scratch.writeVarint(termPositions.size());
        dictionary.write(scratch);
        previousTerm = utf8;
    }

    /** Completes the files and forces them to disk. */
    void finish() throws IOException {
        long sparseIndexStart = dictionary.position();
        dictionary.write(sparseIndex);
        writeFooter(dictionary, sparseIndexStart, termCount, 0);

        long documentTableStart = documents.position();
        documents.write(documentTable);
        writeFooter(documents, documentTableStart, docCount, totalLength);

        for (SegmentFile.Writer file : new SegmentFile.Writer[] {dictionary, postings, positions, documents}) {
            file.sync();
        }
    }

    /** Fixed size, so a reader can find it from the end of the file. */
    private void writeFooter(SegmentFile.Writer file, long tableStart, long count, long total) throws IOException {
        scratch.clear();
        for (long value : new long[] {tableStart, count, total, SegmentFile.MAGIC}) {
            for (int shift = 56; shift >= 0; shift -= 8) scratch.writeByte((int) (value >>> shift));
        }
        file.write(scratch);
    }

    @Override public void close() throws IOException {
        try (dictionary; postings; positions; documents) {
            // try-with-resources closes all four even if one of them fails
        }
    }
}

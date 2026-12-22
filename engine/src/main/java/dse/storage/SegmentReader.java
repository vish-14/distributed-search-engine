package dse.storage;

import dse.index.LeafIndex;
import dse.index.Postings;
import dse.index.StoredDoc;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Reads one segment. In memory: the length and file offset of each document, and every 64th
 * term. Everything else is read from the files when needed. Safe for concurrent use.
 */
final class SegmentReader extends RefCounted implements LeafIndex {
    private static final int FOOTER_BYTES = 4 * Long.BYTES;

    /** Dictionary entry: where to find the term's data. */
    record TermInfo(String term, int docFreq, long postingsStart, int postingsLength,
                    long positionsStart, int positionsLength) {}

    private final Path directory;
    private final String name;
    private final List<SegmentFile.Reader> files = new ArrayList<>();
    private final SegmentFile.Reader dictionary;
    private final SegmentFile.Reader postings;
    private final SegmentFile.Reader positions;
    private final SegmentFile.Reader documents;
    private volatile boolean deleteWhenFree;

    private final int[] docLengths;
    private final long[] docStarts;  // one extra entry: the end of the last document
    private final long totalLength;

    private final String[] blockFirstTerm;
    private final long[] blockStart;  // one extra entry: the end of the last block

    SegmentReader(Path directory, String name) throws IOException {
        this.directory = directory;
        this.name = name;
        try {
            dictionary = open(SegmentFile.DICTIONARY);
            postings = open(SegmentFile.POSTINGS);
            positions = open(SegmentFile.POSITIONS);
            documents = open(SegmentFile.DOCUMENTS);

            ByteBuffer footer = footer(documents);
            long tableStart = footer.getLong();
            int docCount = Math.toIntExact(footer.getLong());
            totalLength = footer.getLong();
            ByteReader table = table(documents, tableStart);
            docLengths = new int[docCount];
            docStarts = new long[docCount + 1];
            for (int doc = 0; doc < docCount; doc++) {
                docStarts[doc + 1] = docStarts[doc] + table.readVarint();
                docLengths[doc] = table.readVarint();
            }

            footer = footer(dictionary);
            tableStart = footer.getLong();
            long termCount = footer.getLong();
            int blocks = Math.toIntExact((termCount + SegmentWriter.TERMS_PER_BLOCK - 1) / SegmentWriter.TERMS_PER_BLOCK);
            table = table(dictionary, tableStart);
            blockFirstTerm = new String[blocks];
            blockStart = new long[blocks + 1];
            for (int i = 0; i < blocks; i++) {
                blockFirstTerm[i] = table.readString();
                blockStart[i] = table.readVarlong();
            }
            blockStart[blocks] = tableStart;
        } catch (IOException | RuntimeException e) {
            closeFiles();
            throw e;
        }
    }

    private SegmentFile.Reader open(String extension) throws IOException {
        SegmentFile.Reader file = new SegmentFile.Reader(directory.resolve(name + extension));
        files.add(file);
        return file;
    }

    private ByteBuffer footer(SegmentFile.Reader file) throws IOException {
        if (file.size() < FOOTER_BYTES) throw new IOException("incomplete segment " + name);
        ByteBuffer footer = ByteBuffer.wrap(file.read(file.size() - FOOTER_BYTES, FOOTER_BYTES));
        if (footer.getLong(3 * Long.BYTES) != SegmentFile.MAGIC) {
            throw new IOException("segment " + name + " is damaged or from another version");
        }
        return footer;
    }

    private static ByteReader table(SegmentFile.Reader file, long start) throws IOException {
        return new ByteReader(file.read(start, Math.toIntExact(file.size() - FOOTER_BYTES - start)));
    }

    String name() {
        return name;
    }

    /** Binary search in memory for the right block, then one small read and a scan of it. */
    TermInfo find(String term) {
        int block = Arrays.binarySearch(blockFirstTerm, term);
        if (block < 0) block = -block - 2;  // the last block whose first term is smaller
        if (block < 0) return null;
        BlockCursor cursor = new BlockCursor(block);
        while (cursor.hasNext()) {
            TermInfo info = cursor.next();
            int order = info.term().compareTo(term);
            if (order == 0) return info;
            if (order > 0) return null;
        }
        return null;
    }

    /** Decodes the entries of one dictionary block. */
    private final class BlockCursor {
        private final ByteReader in;
        private long postingsStart;
        private long positionsStart;
        private byte[] term = new byte[64];

        BlockCursor(int block) {
            in = new ByteReader(dictionary.read(blockStart[block], (int) (blockStart[block + 1] - blockStart[block])));
            postingsStart = in.readVarlong();
            positionsStart = in.readVarlong();
        }

        boolean hasNext() {
            return in.hasMore();
        }

        TermInfo next() {
            int shared = in.readVarint();
            int rest = in.readVarint();
            if (shared + rest > term.length) term = Arrays.copyOf(term, (shared + rest) * 2);
            in.readBytes(term, shared, rest);  // the shared prefix is still there from the last entry
            TermInfo info = new TermInfo(new String(term, 0, shared + rest, StandardCharsets.UTF_8),
                    in.readVarint(), postingsStart, in.readVarint(), positionsStart, in.readVarint());
            postingsStart += info.postingsLength();
            positionsStart += info.positionsLength();
            return info;
        }
    }

    /** All terms in order. Used by merges. */
    Iterator<TermInfo> terms() {
        return new Iterator<>() {
            private int nextBlock;
            private BlockCursor cursor;

            @Override public boolean hasNext() {
                return (cursor != null && cursor.hasNext()) || nextBlock < blockFirstTerm.length;
            }

            @Override public TermInfo next() {
                if (!hasNext()) throw new NoSuchElementException();
                if (cursor == null || !cursor.hasNext()) cursor = new BlockCursor(nextBlock++);
                return cursor.next();
            }
        };
    }

    Postings postings(TermInfo info) {
        return new SegmentPostings(postings.read(info.postingsStart(), info.postingsLength()), info.docFreq(),
                positions, info.positionsStart(), info.positionsLength());
    }

    /** Document number for a caller's id, or -1. */
    int findDocument(String id) {
        Postings p = postings(LeafIndex.idTerm(id));
        return p == null ? -1 : p.next();
    }

    @Override public int docCount() {
        return docLengths.length;
    }

    @Override public long totalLength() {
        return totalLength;
    }

    @Override public int docLength(int doc) {
        return docLengths[doc];
    }

    @Override public int docFreq(String term) {
        TermInfo info = find(term);
        return info == null ? 0 : info.docFreq();
    }

    @Override public Postings postings(String term) {
        TermInfo info = find(term);
        return info == null ? null : postings(info);
    }

    @Override public StoredDoc storedDoc(int doc) {
        ByteReader in = new ByteReader(documents.read(docStarts[doc], (int) (docStarts[doc + 1] - docStarts[doc])));
        return new StoredDoc(in.readString(), in.readString(), in.readString());
    }

    long sizeInBytes() {
        long total = 0;
        try {
            for (SegmentFile.Reader file : files) total += file.size();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return total;
    }

    /** Call once a merge has replaced this segment. Windows cannot delete a file that is open. */
    void deleteWhenFree() {
        deleteWhenFree = true;
    }

    @Override void free() {
        closeFiles();
        if (deleteWhenFree) deleteFiles(directory, name);
    }

    private void closeFiles() {
        for (SegmentFile.Reader file : files) {
            try {
                file.close();
            } catch (IOException e) {
                // Opened only for reading, so nothing can be lost.
            }
        }
    }

    static void deleteFiles(Path directory, String name) {
        for (String extension : List.of(SegmentFile.DICTIONARY, SegmentFile.POSTINGS,
                SegmentFile.POSITIONS, SegmentFile.DOCUMENTS)) {
            try {
                Files.deleteIfExists(directory.resolve(name + extension));
            } catch (IOException e) {
                // Harmless: files the manifest does not list are removed at the next start.
            }
        }
    }
}

package dse.storage;

import dse.index.Postings;

/** Posting list read from a segment. Decodes one block at a time and can skip whole blocks. */
final class SegmentPostings implements Postings {
    /** Only for measuring what skipping is worth: -Ddse.noSkips=true decodes every block. */
    private static final boolean NO_SKIPS = Boolean.getBoolean("dse.noSkips");

    private final ByteReader in;
    private final SegmentFile.Reader positionsFile;
    private final int docFreq;

    // One entry per block, from the skip table.
    private final int[] blockLastDoc;
    private final int[] blockStart;
    private final long[] blockPositionStart;  // one extra entry: the end of the last block

    private final int[] docs = new int[SegmentWriter.BLOCK_SIZE];
    private final int[] freqs = new int[SegmentWriter.BLOCK_SIZE];
    private int block = -1;
    private int blockLength;
    private int index;
    private int doc = -1;

    // Positions are read only when a phrase asks for them.
    private ByteReader blockPositions;
    private int positionsLoadedForBlock = -1;
    private int nextPositionsIndex;  // the posting whose positions blockPositions points at

    SegmentPostings(byte[] bytes, int docFreq, SegmentFile.Reader positionsFile,
                    long positionsStart, int positionsLength) {
        this.in = new ByteReader(bytes);
        this.docFreq = docFreq;
        this.positionsFile = positionsFile;
        int blocks = (docFreq + SegmentWriter.BLOCK_SIZE - 1) / SegmentWriter.BLOCK_SIZE;
        blockLastDoc = new int[blocks];
        blockStart = new int[blocks];
        blockPositionStart = new long[blocks + 1];
        blockPositionStart[0] = positionsStart;
        if (blocks == 1) {
            blockLastDoc[0] = NO_MORE_DOCS - 1;  // unknown, and never needed to skip
            blockPositionStart[1] = positionsStart + positionsLength;
        } else {
            readSkipTable(blocks);
        }
    }

    private void readSkipTable(int blocks) {
        int lastDoc = -1;
        int start = 0;
        for (int i = 0; i < blocks; i++) {
            lastDoc += in.readVarint();
            blockLastDoc[i] = lastDoc;
            blockStart[i] = start;
            start += in.readVarint();
            blockPositionStart[i + 1] = blockPositionStart[i] + in.readVarint();
        }
        int firstBlock = in.position();  // blocks begin right after the table
        for (int i = 0; i < blocks; i++) blockStart[i] += firstBlock;
    }

    private void decodeBlock(int newBlock) {
        block = newBlock;
        blockLength = Math.min(SegmentWriter.BLOCK_SIZE, docFreq - block * SegmentWriter.BLOCK_SIZE);
        in.seek(blockStart[block]);
        int current = block == 0 ? -1 : blockLastDoc[block - 1];
        for (int i = 0; i < blockLength; i++) {
            current += in.readVarint();
            docs[i] = current;
            freqs[i] = in.readVarint();
        }
        index = 0;
    }

    @Override public int doc() {
        return doc;
    }

    @Override public int next() {
        if (doc == NO_MORE_DOCS) return doc;
        if (++index >= blockLength) {
            if (block + 1 == blockStart.length) return doc = NO_MORE_DOCS;
            decodeBlock(block + 1);
        }
        return doc = docs[index];
    }

    @Override public int advance(int target) {
        if (doc >= target) return doc;
        if (!NO_SKIPS && (block < 0 || blockLastDoc[block] < target)) {
            int next = block + 1;
            while (next < blockStart.length && blockLastDoc[next] < target) next++;
            if (next == blockStart.length) return doc = NO_MORE_DOCS;
            decodeBlock(next);
            doc = docs[0];
        }
        while (doc < target) next();
        return doc;
    }

    @Override public int freq() {
        return freqs[index];
    }

    @Override public int[] positions() {
        if (positionsLoadedForBlock != block) {
            long start = blockPositionStart[block];
            blockPositions = new ByteReader(positionsFile.read(start, (int) (blockPositionStart[block + 1] - start)));
            positionsLoadedForBlock = block;
            nextPositionsIndex = 0;
        } else if (nextPositionsIndex > index) {  // asked twice for the same document
            blockPositions.seek(0);
            nextPositionsIndex = 0;
        }
        for (; nextPositionsIndex < index; nextPositionsIndex++) {
            for (int i = 0; i < freqs[nextPositionsIndex]; i++) blockPositions.readVarint();
        }
        int[] out = new int[freqs[index]];
        int position = 0;
        for (int i = 0; i < out.length; i++) {
            position += blockPositions.readVarint();
            out[i] = position;
        }
        nextPositionsIndex++;
        return out;
    }

    @Override public long cost() {
        return docFreq;
    }
}

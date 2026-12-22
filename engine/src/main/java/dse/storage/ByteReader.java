package dse.storage;

import java.nio.charset.StandardCharsets;

/** Reads back what {@link ByteWriter} wrote. */
final class ByteReader {
    private final byte[] bytes;
    private int position;

    ByteReader(byte[] bytes) {
        this.bytes = bytes;
    }

    int readVarint() {
        return (int) readVarlong();
    }

    long readVarlong() {
        long value = 0;
        int shift = 0;
        byte b;
        do {
            b = bytes[position++];
            value |= (long) (b & 0x7F) << shift;
            shift += 7;
        } while (b < 0);  // top bit set: more bytes follow
        return value;
    }

    void readBytes(byte[] target, int from, int length) {
        System.arraycopy(bytes, position, target, from, length);
        position += length;
    }

    String readString() {
        int length = readVarint();
        String s = new String(bytes, position, length, StandardCharsets.UTF_8);
        position += length;
        return s;
    }

    int position() {
        return position;
    }

    void seek(int newPosition) {
        position = newPosition;
    }

    boolean hasMore() {
        return position < bytes.length;
    }
}

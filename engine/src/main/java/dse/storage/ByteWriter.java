package dse.storage;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Growable byte array with varint support. A varint keeps 7 bits per byte and uses the top bit
 * for "more follows", so values below 128 take one byte instead of four.
 */
final class ByteWriter {
    private byte[] bytes = new byte[256];
    private int size;

    void writeByte(int b) {
        if (size == bytes.length) bytes = Arrays.copyOf(bytes, size * 2);
        bytes[size++] = (byte) b;
    }

    /** Also used for ints. The value must not be negative. */
    void writeVarint(long value) {
        while (value > 0x7F) {
            writeByte((int) (value & 0x7F) | 0x80);
            value >>>= 7;
        }
        writeByte((int) value);
    }

    void writeBytes(byte[] source, int from, int length) {
        if (size + length > bytes.length) bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, size + length));
        System.arraycopy(source, from, bytes, size, length);
        size += length;
    }

    void writeString(String s) {
        byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
        writeVarint(utf8.length);
        writeBytes(utf8, 0, utf8.length);
    }

    void append(ByteWriter other) {
        writeBytes(other.bytes, 0, other.size);
    }

    int size() {
        return size;
    }

    void clear() {
        size = 0;
    }

    /** The backing array. Only the first size() bytes are valid. */
    byte[] array() {
        return bytes;
    }
}

package dse.storage;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** The two ways segment files are used: written once from start to end, then read at any offset. */
final class SegmentFile {
    static final String DICTIONARY = ".dict";
    static final String POSTINGS = ".post";
    static final String POSITIONS = ".pos";
    static final String DOCUMENTS = ".docs";

    /** Last bytes of a complete file. Changes when the format does. */
    static final int MAGIC = 0x44534531;  // "DSE1"

    private SegmentFile() {}

    static final class Writer implements Closeable {
        private final FileOutputStream file;
        private final BufferedOutputStream out;
        private long position;

        Writer(Path path) throws IOException {
            file = new FileOutputStream(path.toFile());
            out = new BufferedOutputStream(file, 1 << 16);
        }

        void write(ByteWriter bytes) throws IOException {
            out.write(bytes.array(), 0, bytes.size());
            position += bytes.size();
        }

        long position() {
            return position;
        }

        /** Returns once the data is on disk, not only in the operating system's cache. */
        void sync() throws IOException {
            out.flush();
            file.getChannel().force(true);
        }

        @Override public void close() throws IOException {
            out.close();
        }
    }

    static final class Reader implements Closeable {
        private final FileChannel channel;

        Reader(Path path) throws IOException {
            channel = FileChannel.open(path, StandardOpenOption.READ);
        }

        /** Thread-safe: reads at an explicit offset and never moves a shared file position. */
        byte[] read(long offset, int length) {
            ByteBuffer buffer = ByteBuffer.allocate(length);
            try {
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer, offset + buffer.position()) < 0) {
                        throw new EOFException("segment file is shorter than expected");
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return buffer.array();
        }

        long size() throws IOException {
            return channel.size();
        }

        @Override public void close() throws IOException {
            channel.close();
        }
    }
}

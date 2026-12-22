package dse.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * The list of files that make up the index. Replacing this one small file is what commits a
 * change: a file that is not listed here does not exist as far as the index is concerned.
 *
 * <pre>
 *   dse 1
 *   next 7                 number for the next file
 *   segment s3 s3-5.del    segment and its deletes file, or "-"
 *   segment s6 -
 *   crc 1a2b3c4d
 * </pre>
 */
record Manifest(long nextFile, List<Entry> entries) {
    record Entry(String segment, String deletesFile) {}

    static final String FILE = "MANIFEST";
    private static final String TEMP_FILE = "MANIFEST.tmp";

    static Manifest read(Path directory) throws IOException {
        Path file = directory.resolve(FILE);
        if (!Files.exists(file)) return new Manifest(1, List.of());
        String text = Files.readString(file);
        int crcStart = text.lastIndexOf("crc ");
        if (crcStart < 0 || !text.substring(crcStart).strip().equals("crc " + crc(text.substring(0, crcStart)))) {
            throw new IOException("damaged manifest: " + file);
        }
        String[] lines = text.substring(0, crcStart).split("\n");
        if (!lines[0].equals("dse 1")) throw new IOException("unknown index version: " + lines[0]);
        List<Entry> entries = new ArrayList<>();
        for (int i = 2; i < lines.length; i++) {
            String[] parts = lines[i].split(" ");
            entries.add(new Entry(parts[1], parts[2].equals("-") ? null : parts[2]));
        }
        return new Manifest(Long.parseLong(lines[1].substring("next ".length())), entries);
    }

    /**
     * Write a temp file, fsync it, rename it over the old one, fsync the directory. A crash at
     * any point leaves either the complete old manifest or the complete new one.
     */
    void write(Path directory) throws IOException {
        StringBuilder text = new StringBuilder("dse 1\nnext " + nextFile + "\n");
        for (Entry e : entries) {
            text.append("segment ").append(e.segment()).append(' ')
                    .append(e.deletesFile() == null ? "-" : e.deletesFile()).append('\n');
        }
        String crc = crc(text.toString());
        text.append("crc ").append(crc).append('\n');

        Path temp = directory.resolve(TEMP_FILE);
        writeAndSync(temp, text.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(temp, directory.resolve(FILE), StandardCopyOption.ATOMIC_MOVE);
        syncDirectory(directory);
    }

    static void writeAndSync(Path file, byte[] bytes) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }

    /** Makes new and renamed files survive a power cut. Windows has no way to open a directory. */
    private static void syncDirectory(Path directory) throws IOException {
        if (System.getProperty("os.name").startsWith("Windows")) return;
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    private static String crc(String text) {
        CRC32 crc = new CRC32();
        crc.update(text.getBytes(StandardCharsets.UTF_8));
        return Long.toHexString(crc.getValue());
    }
}

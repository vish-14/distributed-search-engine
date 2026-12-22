package dse.storage;

import dse.index.Document;
import dse.index.InMemoryIndex;
import dse.query.Query;
import dse.query.SearchResult;
import dse.query.Searcher;
import dse.score.CollectionStats;
import dse.score.Similarity;
import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.UnaryOperator;

/**
 * The index a program uses: a directory of segments plus a memory buffer.
 *
 * <p>Writes go to the buffer. commit() turns it into a new segment; only then are the changes
 * durable and visible to searches. A background thread merges small segments.
 *
 * <p>Threads: any number may search. Writers take turns on this object's monitor. A merge holds
 * the monitor only to publish its result, so writes continue while it runs.
 */
public final class SearchIndex implements Closeable {
    /**
     * @param memoryLimitBytes buffer size at which a segment is written without waiting for commit()
     * @param mergeFactor      how many segments of similar size trigger a merge
     * @param backgroundMerges false in tests that need full control over the segments
     * @param cacheEntries     how many query results to remember, 0 to turn the cache off
     */
    public record Options(long memoryLimitBytes, int mergeFactor, boolean backgroundMerges, int cacheEntries) {
        public static final Options DEFAULT = new Options(64L << 20, 8, true, 1000);
    }

    public record Stats(long liveDocs, long deletedDocs, int segments, long sizeInBytes, long generation,
                        long cacheHits, long cacheMisses) {}

    private static final System.Logger LOG = System.getLogger(SearchIndex.class.getName());
    private static final String DELETES_EXTENSION = ".del";

    private final Path directory;
    private final Options options;
    private final FileChannel lockFile;
    private final ExecutorService merger =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().name("merger").daemon().factory());
    private final ReentrantLock mergeLock = new ReentrantLock();  // one merge at a time

    private final QueryCache cache;

    private volatile Snapshot snapshot;

    /** Lets a test change the index at the worst moment: merged file written, not yet published. */
    Runnable beforePublishMerge = () -> { };

    // Guarded by "this".
    private InMemoryIndex buffer = new InMemoryIndex();
    private Set<String> bufferedIds = new HashSet<>();
    private Set<String> pendingDeletes = new HashSet<>();
    private long nextFile;
    private boolean closed;

    public static SearchIndex open(Path directory, Options options) throws IOException {
        return new SearchIndex(directory, options);
    }

    private SearchIndex(Path directory, Options options) throws IOException {
        if (options.mergeFactor() < 2) throw new IllegalArgumentException("mergeFactor must be at least 2");
        this.directory = Files.createDirectories(directory);
        this.options = options;
        this.cache = new QueryCache(options.cacheEntries());
        this.lockFile = lock(directory);
        List<Segment> segments = new ArrayList<>();
        try {
            Manifest manifest = Manifest.read(directory);
            deleteUnlistedFiles(manifest);
            nextFile = manifest.nextFile();
            for (Manifest.Entry entry : manifest.entries()) {
                segments.add(new Segment(new SegmentReader(directory, entry.segment()),
                        readDeletes(entry.deletesFile()), entry.deletesFile()));
            }
            snapshot = new Snapshot(0, segments);
        } catch (IOException | RuntimeException e) {
            lockFile.close();
            throw e;
        } finally {
            segments.forEach(s -> s.reader().release());  // the snapshot holds its own reference
        }
    }

    /** Two processes writing the same directory would destroy it. */
    private static FileChannel lock(Path directory) throws IOException {
        FileChannel channel = FileChannel.open(directory.resolve("LOCK"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock lock = null;
        try {
            lock = channel.tryLock();
        } catch (OverlappingFileLockException e) {
            // held by this same process
        }
        if (lock == null) {
            channel.close();
            throw new IOException("index is already open: " + directory);
        }
        return channel;
    }

    /** Removes what a crash left behind: segments and deletes files that were never committed. */
    private void deleteUnlistedFiles(Manifest manifest) throws IOException {
        Set<String> listed = new HashSet<>();
        for (Manifest.Entry e : manifest.entries()) {
            for (String extension : List.of(SegmentFile.DICTIONARY, SegmentFile.POSTINGS,
                    SegmentFile.POSITIONS, SegmentFile.DOCUMENTS)) {
                listed.add(e.segment() + extension);
            }
            if (e.deletesFile() != null) listed.add(e.deletesFile());
        }
        // Matches only names this class creates, so unrelated files in the directory are safe.
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "s[0-9]*.{dict,post,pos,docs,del}")) {
            for (Path file : files) {
                if (!listed.contains(file.getFileName().toString())) Files.delete(file);
            }
        }
    }

    // ---- searching ----

    public SearchResult search(Query query, int k, Similarity similarity) {
        return search(query, k, similarity, null);
    }

    /**
     * Searches with collection numbers supplied by the caller, which is how a shard gives global
     * scores. If {@code stats} is null, this index's own numbers are used.
     */
    public SearchResult search(Query query, int k, Similarity similarity, CollectionStats stats) {
        Snapshot current = acquire();
        try {
            QueryCache.Key key = new QueryCache.Key(current.generation, query, k, similarity, stats);
            if (options.cacheEntries() > 0) {
                SearchResult cached = cache.get(key);
                if (cached != null) return cached;
            }
            CollectionStats used = stats != null ? stats : Searcher.stats(current.leaves, query.distinctTerms());
            SearchResult result = Searcher.search(current.leaves, query, k, similarity, used);
            if (options.cacheEntries() > 0) cache.put(key, result);
            return result;
        } finally {
            current.release();
        }
    }

    public CollectionStats collectionStats(Set<String> terms) {
        Snapshot current = acquire();
        try {
            return Searcher.stats(current.leaves, terms);
        } finally {
            current.release();
        }
    }

    public Stats stats() {
        Snapshot current = acquire();
        try {
            long live = 0;
            long deleted = 0;
            long bytes = 0;
            for (Segment s : current.segments) {
                live += s.liveDocs();
                deleted += s.deleted().cardinality();
                bytes += s.reader().sizeInBytes();
            }
            return new Stats(live, deleted, current.segments.size(), bytes, current.generation,
                    cache.hits(), cache.misses());
        } finally {
            current.release();
        }
    }

    private Snapshot acquire() {
        while (true) {
            Snapshot current = snapshot;
            if (current == null) throw new IllegalStateException("index is closed");
            // Fails only if a commit replaced it between these two lines. Then take the new one.
            if (current.tryRetain()) return current;
        }
    }

    // ---- writing ----

    /** Adds a document, replacing any with the same id. Not visible or durable until commit(). */
    public synchronized void add(Document document) throws IOException {
        ensureOpen();
        if (bufferedIds.contains(document.id())) commit();  // so each buffer has an id only once
        buffer.add(document);
        bufferedIds.add(document.id());
        if (buffer.estimatedBytes() >= options.memoryLimitBytes()) commit();
    }

    /** Deletes a document if it exists. Not visible or durable until commit(). */
    public synchronized void delete(String id) throws IOException {
        ensureOpen();
        if (bufferedIds.contains(id)) commit();
        pendingDeletes.add(id);
    }

    /** Makes all changes so far durable and visible, in one step. */
    public synchronized void commit() throws IOException {
        ensureOpen();
        if (buffer.docCount() == 0 && pendingDeletes.isEmpty()) return;

        // A buffered document replaces any older one, so its id is deleted from older segments.
        Set<String> idsToDelete = new HashSet<>(pendingDeletes);
        idsToDelete.addAll(bufferedIds);
        List<Segment> segments = new ArrayList<>();
        for (Segment segment : snapshot.segments) segments.add(withDeletes(segment, idsToDelete));

        SegmentReader added = null;
        try {
            if (buffer.docCount() > 0) {
                String name = "s" + nextFile++;
                SegmentWriter.write(buffer, directory, name);
                added = new SegmentReader(directory, name);
                segments.add(new Segment(added, new BitSet(), null));
            }
            publish(segments);
        } finally {
            if (added != null) added.release();  // the snapshot holds its own reference
        }
        buffer = new InMemoryIndex();
        bufferedIds = new HashSet<>();
        pendingDeletes = new HashSet<>();
        if (options.backgroundMerges()) merger.execute(this::mergeInBackground);
    }

    private Segment withDeletes(Segment segment, Set<String> ids) throws IOException {
        BitSet deleted = null;
        for (String id : ids) {
            int doc = segment.reader().findDocument(id);
            if (doc < 0 || segment.deleted().get(doc)) continue;
            if (deleted == null) deleted = (BitSet) segment.deleted().clone();  // searches use the old one
            deleted.set(doc);
        }
        return deleted == null ? segment : new Segment(segment.reader(), deleted, writeDeletes(segment.reader(), deleted));
    }

    private String writeDeletes(SegmentReader reader, BitSet deleted) throws IOException {
        String file = reader.name() + "-" + nextFile++ + DELETES_EXTENSION;
        Manifest.writeAndSync(directory.resolve(file), deleted.toByteArray());
        return file;
    }

    private BitSet readDeletes(String file) throws IOException {
        return file == null ? new BitSet() : BitSet.valueOf(Files.readAllBytes(directory.resolve(file)));
    }

    /** Commits a new list of segments: first on disk, then for searches. Caller holds the monitor. */
    private void publish(List<Segment> segments) throws IOException {
        // Segments whose documents are all gone need no merge, just drop them.
        List<Segment> kept = segments.stream().filter(s -> s.liveDocs() > 0).toList();
        new Manifest(nextFile, kept.stream()
                .map(s -> new Manifest.Entry(s.reader().name(), s.deletesFile())).toList()).write(directory);

        Snapshot old = snapshot;
        snapshot = new Snapshot(old.generation + 1, kept);

        // Files no longer listed. Readers delete their own once the last search is done with them.
        Set<SegmentReader> liveReaders = new HashSet<>();
        Set<String> liveDeletes = new HashSet<>();
        for (Segment s : kept) {
            liveReaders.add(s.reader());
            liveDeletes.add(s.deletesFile());
        }
        List<Segment> before = new ArrayList<>(old.segments);
        before.addAll(segments);
        for (Segment s : before) {
            if (!liveReaders.contains(s.reader())) s.reader().deleteWhenFree();
            if (!liveDeletes.contains(s.deletesFile())) deleteQuietly(s.deletesFile());
        }
        old.release();
    }

    private void deleteQuietly(String file) {
        if (file == null) return;
        try {
            Files.deleteIfExists(directory.resolve(file));
        } catch (IOException e) {
            // Harmless: files the manifest does not list are removed at the next start.
        }
    }

    // ---- merging ----

    private void mergeInBackground() {
        try {
            while (mergeOnce(this::chooseMerge)) { }
        } catch (IOException | RuntimeException e) {
            // The old segments are still complete, so the index stays correct, only slower.
            LOG.log(System.Logger.Level.ERROR, "background merge failed", e);
        }
    }

    /**
     * Size-tiered policy. A segment's tier is its live document count rounded down to a power of
     * mergeFactor, and a tier with mergeFactor segments gets merged. A document moves up a tier
     * each time it is rewritten, so it is rewritten O(log n) times. The smallest tier is merged first.
     */
    private List<Segment> chooseMerge(List<Segment> segments) {
        Map<Integer, List<Segment>> tiers = new TreeMap<>();
        for (Segment segment : segments) {
            int tier = 0;
            for (int n = segment.liveDocs(); n >= options.mergeFactor(); n /= options.mergeFactor()) tier++;
            tiers.computeIfAbsent(tier, t -> new ArrayList<>()).add(segment);
        }
        return tiers.values().stream().filter(t -> t.size() >= options.mergeFactor()).findFirst().orElse(List.of());
    }

    /** Commits, then merges everything into one segment. Deleted documents are then really gone. */
    public void mergeAll() throws IOException {
        commit();
        mergeOnce(all -> all.size() == 1 && all.get(0).deleted().isEmpty() ? List.of() : all);
    }

    /** Merges the segments the policy picks. Returns false if it picked none. */
    private boolean mergeOnce(UnaryOperator<List<Segment>> policy) throws IOException {
        mergeLock.lock();
        Snapshot start = null;
        try {
            start = acquire();  // keeps the inputs readable until the merge is done
            List<Segment> inputs = policy.apply(start.segments);
            if (inputs.isEmpty()) return false;
            String name;
            synchronized (this) {
                ensureOpen();
                name = "s" + nextFile++;
            }
            int[][] newDocs = SegmentMerger.merge(inputs, directory, name);  // slow; writers continue
            SegmentReader merged = new SegmentReader(directory, name);
            try {
                beforePublishMerge.run();
                publishMerge(inputs, merged, newDocs);
            } finally {
                merged.release();  // the snapshot holds its own reference
            }
            return true;
        } finally {
            if (start != null) start.release();
            mergeLock.unlock();
        }
    }

    private synchronized void publishMerge(List<Segment> inputs, SegmentReader merged, int[][] newDocs)
            throws IOException {
        ensureOpen();
        List<Segment> segments = new ArrayList<>(snapshot.segments);
        BitSet deleted = new BitSet();
        for (int i = 0; i < inputs.size(); i++) {
            Segment input = inputs.get(i);
            // Documents deleted while the merge was running were still copied. Delete the copies.
            // If the segment is gone, a commit dropped it because all its documents were deleted.
            Segment now = null;
            for (Segment s : segments) {
                if (s.reader() == input.reader()) now = s;
            }
            for (int doc = 0; doc < input.reader().docCount(); doc++) {
                boolean copied = newDocs[i][doc] >= 0;
                if (copied && (now == null || now.deleted().get(doc))) deleted.set(newDocs[i][doc]);
            }
            segments.remove(now);
        }
        segments.add(new Segment(merged, deleted, deleted.isEmpty() ? null : writeDeletes(merged, deleted)));
        publish(segments);
    }

    // ---- closing ----

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("index is closed");
    }

    /** Commits, waits for a running merge, and closes the files. */
    @Override public void close() throws IOException {
        synchronized (this) {
            if (closed) return;
            commit();
        }
        merger.shutdown();
        try {
            if (!merger.awaitTermination(10, TimeUnit.MINUTES)) throw new IOException("a merge did not finish");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (this) {
            closed = true;
            Snapshot last = snapshot;
            snapshot = null;
            last.release();
            lockFile.close();
        }
    }
}

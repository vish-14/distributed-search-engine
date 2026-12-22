package dse.bench;

import dse.index.Document;
import dse.score.Similarity;
import dse.storage.SearchIndex;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.IndexWriter;

/** Command line for the benchmarks. See the README for the full sequence. */
public final class Main {
    private static final int K = 10;
    private static final int BUFFER_MB = 64;

    private interface DocumentSink {
        void add(Document document) throws IOException;
    }

    private Main() {}

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "extract" -> System.out.println(Corpus.extract(Path.of(args[1]), Path.of(args[2])) + " articles");
            case "queries" -> QuerySet.generate(Path.of(args[1]), Path.of(args[2]));
            case "rare-queries" -> {
                try (SearchIndex index = open(Path.of(args[1]))) {
                    QuerySet.rareAndCommon(index, Path.of(args[2]), Path.of(args[3]));
                }
            }
            case "build" -> build(Path.of(args[1]), Path.of(args[2]));
            case "build-lucene" -> buildLucene(Path.of(args[1]), Path.of(args[2]));
            case "latency" -> {
                try (SearchIndex index = open(Path.of(args[1]))) {
                    Latency.everyQuery("This engine", Path.of(args[2]), q -> index.search(q, K, Similarity.BM25));
                }
            }
            case "latency-lucene" -> {
                try (LuceneIndex index = new LuceneIndex(Path.of(args[1]))) {
                    Latency.everyQuery("Lucene", Path.of(args[2]), q -> index.search(q, K));
                }
            }
            case "cache" -> {
                for (int entries : new int[] {0, 200}) {
                    try (SearchIndex index = SearchIndex.open(Path.of(args[1]),
                            new SearchIndex.Options(BUFFER_MB << 20, 8, true, entries))) {
                        Latency.zipfReplay("Warm-up, ignore", Path.of(args[2]), 20_000, q -> index.search(q, K, Similarity.BM25));
                    }
                    // Reopen, so that the measured run starts with an empty cache but compiled code.
                    try (SearchIndex index = SearchIndex.open(Path.of(args[1]),
                            new SearchIndex.Options(BUFFER_MB << 20, 8, true, entries))) {
                        Latency.zipfReplay("Cache of " + entries + " entries", Path.of(args[2]), 20_000,
                                q -> index.search(q, K, Similarity.BM25));
                        System.out.println("hits " + index.stats().cacheHits() + ", misses " + index.stats().cacheMisses());
                    }
                }
            }
            case "scifact" -> SciFact.run(Path.of(args[1]), Files.createTempDirectory("scifact"));
            default -> throw new IllegalArgumentException("unknown command: " + args[0]);
        }
    }

    private static SearchIndex open(Path directory) throws IOException {
        return SearchIndex.open(directory, new SearchIndex.Options(BUFFER_MB << 20, 8, true, 0));
    }

    private static void build(Path corpus, Path directory) throws IOException {
        long start = System.nanoTime();
        try (SearchIndex index = open(directory)) {
            addAll(corpus, index::add);
            index.commit();
            report("added", start);
            index.mergeAll();
            report("merged to one segment", start);
            System.out.println(index.stats());
        }
    }

    private static void buildLucene(Path corpus, Path directory) throws IOException {
        long start = System.nanoTime();
        try (IndexWriter writer = LuceneIndex.writer(directory, new StandardAnalyzer(), BUFFER_MB)) {
            addAll(corpus, d -> writer.addDocument(LuceneIndex.convert(d)));
            writer.commit();
            report("added", start);
            writer.forceMerge(1);
            writer.commit();
            report("merged to one segment", start);
        }
        try (var files = Files.list(directory)) {
            System.out.printf(Locale.ROOT, "%.1f MB%n", files.mapToLong(f -> f.toFile().length()).sum() / 1e6);
        }
    }

    private static void addAll(Path corpus, DocumentSink sink) throws IOException {
        Corpus.forEach(corpus, d -> {
            try {
                sink.add(d);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private static void report(String step, long start) {
        System.out.printf(Locale.ROOT, "%s after %.1f s%n", step, (System.nanoTime() - start) / 1e9);
    }
}

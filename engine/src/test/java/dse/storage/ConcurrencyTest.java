package dse.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dse.index.Document;
import dse.query.QueryParser;
import dse.query.SearchResult;
import dse.query.SearchResult.Hit;
import dse.score.Similarity;
import dse.storage.SearchIndex.Options;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Searches and writes while segments are being merged in the background. */
class ConcurrencyTest {
    private static final Options MANUAL = new Options(Long.MAX_VALUE, 4, false, 0);

    @TempDir Path dir;

    private static Document doc(String id, String body) {
        return new Document(id, "", body);
    }

    @Test void searchesStayConsistentDuringWritesAndMerges() throws Exception {
        // Every batch replaces the same 20 documents, so whole segments die while being merged.
        // A search must always see exactly 20: never a mix of two batches, never a deleted copy.
        try (SearchIndex index = SearchIndex.open(dir, new Options(Long.MAX_VALUE, 2, true, 0));
             ExecutorService readers = Executors.newFixedThreadPool(3)) {
            addBatch(index, 0);
            AtomicBoolean done = new AtomicBoolean();
            List<Future<Integer>> results = new ArrayList<>();
            for (int r = 0; r < 3; r++) {
                results.add(readers.submit(() -> {
                    int searches = 0;
                    while (!done.get()) {
                        SearchResult result = index.search(QueryParser.parse("common"), 100, Similarity.BM25);
                        assertEquals(20, result.totalHits());
                        assertEquals(1, result.hits().stream().map(Hit::snippet).distinct().count());
                        searches++;
                    }
                    return searches;
                }));
            }
            try {
                for (int batch = 1; batch <= 150; batch++) {
                    addBatch(index, batch);
                    if (batch % 10 == 0) index.mergeAll();
                }
            } finally {
                done.set(true);
            }
            for (Future<Integer> result : results) assertTrue(result.get() > 0);
        }
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            assertEquals(20, index.stats().liveDocs());
            assertEquals(List.of(), index.search(QueryParser.parse("batch149"), 10, Similarity.BM25).hits());
        }
    }

    private static void addBatch(SearchIndex index, int batch) throws IOException {
        for (int i = 0; i < 20; i++) index.add(doc("d" + i, "common batch" + batch));
        index.commit();
    }

    @Test void deletesDuringAMergeAreNotLost() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            for (String id : List.of("a1", "a2", "b1", "c1", "c2")) {
                index.add(doc(id, "x"));
                if (!id.equals("a1") && !id.equals("c1")) index.commit();  // segments a1 a2 | b1 | c1 c2
            }
            index.beforePublishMerge = () -> {
                try {
                    index.delete("a1");  // one document of a segment
                    index.delete("b1");  // a whole segment, which the commit then drops
                    index.add(doc("c2", "x replaced"));
                    index.commit();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            };
            index.mergeAll();
            SearchResult result = index.search(QueryParser.parse("x"), 10, Similarity.BM25);
            assertEquals(List.of("a2", "c1", "c2"), result.hits().stream().map(Hit::id).sorted().toList());
            assertEquals(1, index.search(QueryParser.parse("replaced"), 10, Similarity.BM25).totalHits());
        }
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            assertEquals(3, index.stats().liveDocs());
        }
    }

    @Test void backgroundMergesKeepTheSegmentCountSmallAndRemoveOldFiles() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, new Options(Long.MAX_VALUE, 4, true, 0))) {
            for (int i = 0; i < 100; i++) {
                index.add(doc("d" + i, "x"));
                index.commit();
            }
        }
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            assertEquals(100, index.search(QueryParser.parse("x"), 1, Similarity.BM25).totalHits());
            int segments = index.stats().segments();
            assertTrue(segments <= 12, segments + " segments");  // at most 3 in each of 4 tiers
            try (var files = Files.list(dir)) {
                assertEquals(segments * 4 + 2, files.count());   // plus MANIFEST and LOCK
            }
        }
    }
}

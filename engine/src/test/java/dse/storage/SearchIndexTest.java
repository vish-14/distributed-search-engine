package dse.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dse.BruteForce;
import dse.index.Document;
import dse.query.Query;
import dse.query.QueryParser;
import dse.query.SearchResult;
import dse.query.SearchResult.Hit;
import dse.score.Similarity;
import dse.storage.SearchIndex.Options;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SearchIndexTest {
    private static final Options MANUAL = new Options(Long.MAX_VALUE, 4, false, 100);

    @TempDir Path dir;

    private static Document doc(String id, String body) {
        return new Document(id, "", body);
    }

    private static Set<String> ids(SearchIndex index, String query) {
        return index.search(QueryParser.parse(query), 10_000, Similarity.BM25).hits().stream()
                .map(Hit::id).collect(Collectors.toCollection(TreeSet::new));
    }

    @Test void changesAreVisibleAndDurableOnlyAfterCommit() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            index.add(doc("1", "hello world"));
            assertEquals(Set.of(), ids(index, "hello"));
            index.commit();
            assertEquals(Set.of("1"), ids(index, "hello"));
        }
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            assertEquals(Set.of("1"), ids(index, "hello"));
            Hit hit = index.search(QueryParser.parse("world"), 1, Similarity.BM25).hits().get(0);
            assertEquals("hello world", hit.snippet());
        }
    }

    @Test void addingTheSameIdReplacesTheDocument() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            index.add(doc("1", "old"));
            index.add(doc("1", "newer"));   // replaced while still in the buffer
            index.commit();
            assertEquals(Set.of(), ids(index, "old"));
            index.add(doc("1", "newest"));  // replaced once it is in a segment
            index.commit();
            assertEquals(Set.of(), ids(index, "newer"));
            assertEquals(Set.of("1"), ids(index, "newest"));
            assertEquals(1, index.stats().liveDocs());
        }
    }

    @Test void deleteThenAddAndAddThenDelete() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            index.add(doc("1", "x"));
            index.add(doc("2", "x"));
            index.commit();
            index.delete("1");
            index.add(doc("1", "x again"));
            index.add(doc("3", "x"));
            index.delete("3");
            index.delete("no such id");
            index.commit();
            assertEquals(Set.of("1", "2"), ids(index, "x"));
        }
    }

    @Test void smallMemoryLimitSpillsAndTheMergedResultIsTheSame() throws IOException {
        Random random = new Random(6);
        List<Document> documents = new ArrayList<>();
        for (int i = 0; i < 3_000; i++) documents.add(BruteForce.randomDocument(random, "d" + i));
        BruteForce oracle = new BruteForce(documents);
        List<Query> queries = new ArrayList<>();
        for (int q = 0; q < 60; q++) queries.add(BruteForce.randomQuery(random, 2));

        try (SearchIndex index = SearchIndex.open(dir, new Options(100_000, 4, false, 0))) {
            for (Document d : documents) index.add(d);
            index.commit();
            assertTrue(index.stats().segments() > 5, "expected spills, got " + index.stats());
            for (Query q : queries) oracle.check(q, 10, index.search(q, 10, Similarity.BM25));
            index.mergeAll();
            assertEquals(1, index.stats().segments());
            for (Query q : queries) oracle.check(q, 10, index.search(q, 10, Similarity.BM25));
        }
    }

    @Test void randomEditsMatchAModel() throws IOException {
        Random random = new Random(7);
        Map<String, Document> model = new HashMap<>();
        SearchIndex index = SearchIndex.open(dir, MANUAL);
        for (int step = 0; step < 1_500; step++) {
            String id = "d" + random.nextInt(150);
            int action = random.nextInt(100);
            if (action < 60) {
                Document d = BruteForce.randomDocument(random, id);
                index.add(d);
                model.put(id, d);
            } else if (action < 90) {
                index.delete(id);
                model.remove(id);
            } else if (action < 96) {
                index.commit();
            } else if (action < 98) {
                index.close();
                index = SearchIndex.open(dir, MANUAL);
            } else {
                // Without deleted documents left, the scores must be those of a fresh index too.
                index.mergeAll();
                BruteForce oracle = new BruteForce(model.values());
                for (int q = 0; q < 10; q++) {
                    Query query = BruteForce.randomQuery(random, 2);
                    oracle.check(query, 10, index.search(query, 10, Similarity.BM25));
                }
            }
        }
        index.commit();
        for (int q = 0; q < 50; q++) {
            Query query = BruteForce.randomQuery(random, 2);
            Set<String> found = index.search(query, 1_000, Similarity.BM25).hits().stream()
                    .map(Hit::id).collect(Collectors.toSet());
            assertEquals(new BruteForce(model.values()).search(query).keySet(), found);
        }
        index.close();
    }

    @Test void leftoversOfACrashedCommitAreIgnoredAndRemoved() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            index.add(doc("1", "x"));
        }
        Files.writeString(dir.resolve("s99.post"), "half written");
        Files.writeString(dir.resolve("s1-98.del"), "half written");
        Files.writeString(dir.resolve("MANIFEST.tmp"), "half wri");
        Files.writeString(dir.resolve("notes.txt"), "not ours");
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            assertEquals(Set.of("1"), ids(index, "x"));
        }
        assertTrue(Files.notExists(dir.resolve("s99.post")));
        assertTrue(Files.notExists(dir.resolve("s1-98.del")));
        assertTrue(Files.exists(dir.resolve("notes.txt")));
    }

    @Test void damageIsReportedNotIgnored() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            index.add(doc("1", "x"));
        }
        Path manifest = dir.resolve("MANIFEST");
        String text = Files.readString(manifest);
        Files.writeString(manifest, text.replace("segment s1", "segment s2"));
        assertThrows(IOException.class, () -> SearchIndex.open(dir, MANUAL));

        Files.writeString(manifest, text);
        Path dictionary = dir.resolve("s1.dict");
        byte[] bytes = Files.readAllBytes(dictionary);
        Files.write(dictionary, Arrays.copyOf(bytes, bytes.length - 1));
        assertThrows(IOException.class, () -> SearchIndex.open(dir, MANUAL));
    }

    @Test void cacheAnswersRepeatsButNeverAfterAChange() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            index.add(doc("1", "x"));
            index.commit();
            ids(index, "x");
            assertEquals(Set.of("1"), ids(index, "x"));
            assertEquals(1, index.stats().cacheHits());
            index.add(doc("2", "x"));
            index.commit();
            assertEquals(Set.of("1", "2"), ids(index, "x"));
            assertEquals(1, index.stats().cacheHits());
        }
    }

    @Test void cacheKeepsTheMostRecentlyUsed() {
        QueryCache cache = new QueryCache(2);
        SearchResult result = new SearchResult(0, true, List.of());
        List<QueryCache.Key> keys = new ArrayList<>();
        for (String term : List.of("a", "b", "c")) {
            keys.add(new QueryCache.Key(0, new Query.Term(term), 10, Similarity.BM25, null));
        }
        cache.put(keys.get(0), result);
        cache.put(keys.get(1), result);
        cache.get(keys.get(0));          // now "b" is the least recently used
        cache.put(keys.get(2), result);
        assertEquals(result, cache.get(keys.get(0)));
        assertEquals(null, cache.get(keys.get(1)));
    }

    @Test void aSecondWriterIsRefused() throws IOException {
        try (SearchIndex index = SearchIndex.open(dir, MANUAL)) {
            assertThrows(IOException.class, () -> SearchIndex.open(dir, MANUAL));
        }
        SearchIndex.open(dir, MANUAL).close();
    }
}

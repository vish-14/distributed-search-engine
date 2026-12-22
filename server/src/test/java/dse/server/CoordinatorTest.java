package dse.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dse.index.Document;
import dse.query.QueryParser;
import dse.query.SearchResult;
import dse.query.SearchResult.Hit;
import dse.score.Similarity;
import dse.storage.SearchIndex;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Three real shards over HTTP, compared with one index that holds the same documents. */
class CoordinatorTest {
    private static final InetSocketAddress ANY_PORT = new InetSocketAddress("127.0.0.1", 0);

    @TempDir Path dir;
    private final List<SearchIndex> indexes = new ArrayList<>();
    private final List<HttpApi> shards = new ArrayList<>();
    private final List<String> urls = new ArrayList<>();
    private SearchIndex single;
    private Coordinator coordinator;

    @BeforeEach void start() throws IOException {
        for (int i = 0; i < 3; i++) {
            SearchIndex index = SearchIndex.open(dir.resolve("shard" + i), SearchIndex.Options.DEFAULT);
            HttpApi shard = HttpApi.forShard(index, ANY_PORT);
            shard.start();
            indexes.add(index);
            shards.add(shard);
            urls.add("http://127.0.0.1:" + shard.port());
        }
        coordinator = new Coordinator(urls, Duration.ofSeconds(10));

        Random random = new Random(8);
        List<Document> documents = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            StringBuilder body = new StringBuilder();
            for (int n = 1 + random.nextInt(30); n > 0; n--) body.append((char) ('a' + random.nextInt(12))).append(' ');
            documents.add(new Document("doc" + i, "", body.toString()));
        }
        coordinator.add(documents);
        single = SearchIndex.open(dir.resolve("single"), SearchIndex.Options.DEFAULT);
        for (Document d : documents) single.add(d);
        single.commit();
    }

    @AfterEach void stop() throws IOException {
        shards.forEach(HttpApi::close);
        for (SearchIndex index : indexes) index.close();
        single.close();
    }

    private static Map<String, Double> scores(SearchResult result) {
        Map<String, Double> out = new HashMap<>();
        for (Hit hit : result.hits()) out.put(hit.id(), hit.score());
        return out;
    }

    @Test void documentsAreSpreadOverAllShards() {
        for (SearchIndex index : indexes) assertTrue(index.stats().liveDocs() > 80, index.stats().toString());
    }

    @Test void scoresAreExactlyThoseOfASingleIndex() throws IOException {
        for (String query : List.of("a", "a b", "a AND b", "\"a b\"", "(a AND b) OR \"c d e\"", "l k missing")) {
            SearchResult expected = single.search(QueryParser.parse(query), 1000, Similarity.BM25);
            Backend.SearchResponse actual = coordinator.search(query, 1000);
            assertEquals(List.of(), actual.failedShards());
            assertEquals(expected.totalHits(), actual.result().totalHits());
            assertEquals(scores(expected), scores(actual.result()), query);

            List<Double> top = single.search(QueryParser.parse(query), 10, Similarity.BM25).hits().stream().map(Hit::score).toList();
            assertEquals(top, coordinator.search(query, 10).result().hits().stream().map(Hit::score).toList(), query);
        }
    }

    @Test void deadShardGivesPartialResults() throws IOException {
        shards.get(1).close();
        Backend.SearchResponse response = coordinator.search("a", 1000);
        assertEquals(List.of(urls.get(1)), response.failedShards());
        for (Hit hit : response.result().hits()) assertTrue(!coordinator.shardFor(hit.id()).equals(urls.get(1)));
        assertTrue(response.result().totalHits() > 0);
        assertEquals("degraded", coordinator.health());
        assertEquals(List.of(urls.get(1)), coordinator.stats().get("failedShards"));
    }

    @Test void slowShardIsCutOffAtTheDeadline() throws IOException {
        CountDownLatch testDone = new CountDownLatch(1);
        HttpServer stuck = HttpServer.create(ANY_PORT, 0);
        stuck.createContext("/", exchange -> {
            try {
                testDone.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        stuck.start();
        try {
            String stuckUrl = "http://127.0.0.1:" + stuck.getAddress().getPort();
            Coordinator withStuckShard = new Coordinator(List.of(urls.get(0), stuckUrl), Duration.ofSeconds(2));
            long start = System.nanoTime();
            Backend.SearchResponse response = withStuckShard.search("a", 1000);
            assertTrue(System.nanoTime() - start < 2_500_000_000L);
            assertEquals(List.of(stuckUrl), response.failedShards());
            // What the healthy shard has is still returned, scored with its own numbers.
            assertEquals(scores(indexes.get(0).search(QueryParser.parse("a"), 1000, Similarity.BM25)),
                    scores(response.result()));
        } finally {
            testDone.countDown();
            stuck.stop(0);
        }
    }

    @Test void everythingDownIsAnErrorNotAnEmptyResult() {
        shards.forEach(HttpApi::close);
        assertThrows(Backend.UnavailableException.class, () -> coordinator.search("a", 10));
        assertThrows(Backend.UnavailableException.class, () -> coordinator.add(List.of(new Document("x", "", ""))));
        assertEquals("down", coordinator.health());
    }

    @Test void deleteReachesTheRightShard() throws IOException {
        coordinator.add(List.of(new Document("a/b c", "", "unique")));
        assertEquals(1, coordinator.search("unique", 10).result().totalHits());
        coordinator.delete("a/b c");
        assertEquals(0, coordinator.search("unique", 10).result().totalHits());
    }
}

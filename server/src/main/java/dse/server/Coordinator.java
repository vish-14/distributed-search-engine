package dse.server;

import dse.index.Document;
import dse.query.Query;
import dse.query.QueryParser;
import dse.query.SearchResult;
import dse.query.SearchResult.Hit;
import dse.score.CollectionStats;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Spreads documents over shards by a hash of their id, and answers a search in two rounds:
 * <ol>
 *   <li>Ask every shard for its document count, total length and document frequencies. Add them up.
 *   <li>Send the query with those totals to every shard and merge the k best of each.
 * </ol>
 * Because each shard scores with the global numbers, scores are those of a single index.
 *
 * <p>The first round may use at most half of the time limit. Otherwise one hanging shard would
 * leave the healthy ones no time for the second. A shard that fails or is late is left out and
 * reported.
 */
final class Coordinator implements Backend {
    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(60);
    private static final Comparator<Hit> BEST_FIRST =
            Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::id);

    private final List<String> shards;  // base URLs; the order decides where documents live
    private final Duration searchTimeout;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();

    Coordinator(List<String> shards, Duration searchTimeout) {
        if (shards.isEmpty()) throw new IllegalArgumentException("at least one shard is required");
        this.shards = List.copyOf(shards);
        this.searchTimeout = searchTimeout;
    }

    /** The answers that arrived in time, by shard, and the shards that gave none. */
    private record Answers<T>(Map<String, T> byShard, List<String> failed) {}

    @Override public SearchResponse search(String text, int k) throws IOException {
        Query query = QueryParser.parse(text);  // reject a bad query before bothering the shards
        long start = System.nanoTime();
        long statsDeadline = start + searchTimeout.toNanos() / 2;
        long deadline = start + searchTimeout.toNanos();

        String terms = Json.write(Map.of("terms", List.copyOf(query.distinctTerms())));
        Answers<CollectionStats> stats = askAll(shards, statsDeadline, Wire::collectionStats,
                shard -> post(shard + "/shard/stats", terms));
        CollectionStats global = CollectionStats.sum(List.copyOf(stats.byShard().values()));

        String request = Json.write(Map.of("q", text, "k", k, "stats", Wire.toJson(global)));
        Answers<SearchResult> results = askAll(List.copyOf(stats.byShard().keySet()), deadline, Wire::searchResult,
                shard -> post(shard + "/shard/search", request));

        List<String> failed = new ArrayList<>(stats.failed());
        failed.addAll(results.failed());
        if (failed.size() == shards.size()) throw new UnavailableException("no shard answered in time");
        return new SearchResponse(merge(results.byShard().values(), k), failed);
    }

    /** Any document in the global top k is also in the top k of its own shard. */
    private static SearchResult merge(Iterable<SearchResult> results, int k) {
        long total = 0;
        boolean exact = true;
        List<Hit> hits = new ArrayList<>();
        for (SearchResult result : results) {
            total += result.totalHits();
            exact &= result.totalIsExact();
            hits.addAll(result.hits());
        }
        hits.sort(BEST_FIRST);
        return new SearchResult(total, exact, List.copyOf(hits.subList(0, Math.min(k, hits.size()))));
    }

    @Override public void add(List<Document> documents) throws IOException {
        Map<String, List<Object>> byShard = new LinkedHashMap<>();
        for (Document d : documents) {
            byShard.computeIfAbsent(shardFor(d.id()), s -> new ArrayList<>()).add(Wire.toJson(d));
        }
        Answers<Object> answers = askAll(List.copyOf(byShard.keySet()), System.nanoTime() + WRITE_TIMEOUT.toNanos(),
                Function.identity(), shard -> post(shard + "/documents", Json.write(byShard.get(shard))));
        // Other shards may have stored their part. Adding is idempotent, so the client can just retry.
        if (!answers.failed().isEmpty()) {
            throw new UnavailableException("not stored on " + answers.failed() + "; retry the whole request");
        }
    }

    @Override public void delete(String id) throws IOException {
        String path = "/documents/" + URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
        Answers<Object> answers = askAll(List.of(shardFor(id)), System.nanoTime() + WRITE_TIMEOUT.toNanos(),
                Function.identity(), shard -> HttpRequest.newBuilder(URI.create(shard + path)).DELETE());
        if (!answers.failed().isEmpty()) throw new UnavailableException("not deleted on " + answers.failed());
    }

    /** String.hashCode is defined by the Java specification, so it is the same on every machine. */
    String shardFor(String id) {
        return shards.get(Math.floorMod(id.hashCode(), shards.size()));
    }

    @Override public Map<String, Object> stats() {
        Answers<Object> answers = askAll(shards, System.nanoTime() + searchTimeout.toNanos(),
                Function.identity(), shard -> HttpRequest.newBuilder(URI.create(shard + "/stats")).GET());
        long documents = 0;
        for (Object shard : answers.byShard().values()) documents += Wire.number(Wire.field(shard, "documents"));
        return Map.of("documents", documents, "shards", answers.byShard(), "failedShards", answers.failed());
    }

    @Override public String health() {
        Answers<Object> answers = askAll(shards, System.nanoTime() + searchTimeout.toNanos(),
                Function.identity(), shard -> HttpRequest.newBuilder(URI.create(shard + "/health")).GET());
        if (answers.failed().isEmpty()) return "ok";
        return answers.byShard().isEmpty() ? "down" : "degraded";
    }

    private static HttpRequest.Builder post(String url, String json) {
        return HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json").POST(BodyPublishers.ofString(json));
    }

    /** Sends one request to each target at the same time and waits for all, up to the deadline. */
    private <T> Answers<T> askAll(List<String> targets, long deadline, Function<Object, T> parse,
                                  Function<String, HttpRequest.Builder> request) {
        Map<String, CompletableFuture<T>> pending = new LinkedHashMap<>();
        for (String shard : targets) {
            pending.put(shard, http.sendAsync(request.apply(shard).build(), BodyHandlers.ofString())
                    .orTimeout(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                    .thenApply(response -> parse.apply(successfulBody(response))));
        }
        Map<String, T> byShard = new LinkedHashMap<>();
        List<String> failed = new ArrayList<>();
        pending.forEach((shard, answer) -> {
            try {
                byShard.put(shard, answer.join());
            } catch (CompletionException e) {
                System.getLogger(Coordinator.class.getName())
                        .log(System.Logger.Level.WARNING, shard + " failed: " + e.getCause());
                failed.add(shard);
            }
        });
        return new Answers<>(byShard, failed);
    }

    private static Object successfulBody(HttpResponse<String> response) {
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode() + ": " + response.body());
        }
        return Json.parse(response.body());
    }
}

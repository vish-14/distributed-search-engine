package dse.bench;

import dse.query.Query;
import dse.query.QueryParser;
import dse.query.SearchResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/** Times queries one after another on a single thread, after a warm-up. */
final class Latency {
    interface Engine {
        SearchResult search(Query query) throws IOException;
    }

    private record TimedQuery(String kind, Query query) {}

    private static final int WARM_UP_ROUNDS = 3;
    private static final int ROUNDS = 5;

    private Latency() {}

    private static List<TimedQuery> load(Path file) throws IOException {
        List<TimedQuery> out = new ArrayList<>();
        for (String line : Files.readAllLines(file)) {
            String[] parts = line.split("\t", 2);
            out.add(new TimedQuery(parts[0], QueryParser.parse(parts[1])));
        }
        return out;
    }

    /** Every query is run {@code ROUNDS} times and every run counts. */
    static void everyQuery(String name, Path queries, Engine engine) throws IOException {
        List<TimedQuery> all = load(queries);
        for (int round = 0; round < WARM_UP_ROUNDS; round++) {
            for (TimedQuery q : all) engine.search(q.query());
        }
        Map<String, List<Long>> times = new TreeMap<>();
        for (int round = 0; round < ROUNDS; round++) {
            for (TimedQuery q : all) {
                long start = System.nanoTime();
                engine.search(q.query());
                long took = System.nanoTime() - start;
                times.computeIfAbsent(q.kind(), kind -> new ArrayList<>()).add(took);
                times.computeIfAbsent("all", kind -> new ArrayList<>()).add(took);
            }
        }
        System.out.println(name + "\n| Queries | Runs | p50 ms | p99 ms | mean ms |\n|---|---|---|---|---|");
        times.forEach((kind, values) -> print(kind, values.stream().mapToLong(Long::longValue).toArray()));
    }

    /** Popular queries repeat: rank r is requested in proportion to 1/r (Zipf). Same requests every time. */
    static void zipfReplay(String name, Path queries, int requests, Engine engine) throws IOException {
        List<TimedQuery> all = load(queries);
        Random random = new Random(42);
        Collections.shuffle(all, random);
        double[] cumulative = new double[all.size()];
        double sum = 0;
        for (int i = 0; i < cumulative.length; i++) cumulative[i] = sum += 1.0 / (i + 1);
        long[] times = new long[requests];
        for (int i = 0; i < requests; i++) {
            int slot = Arrays.binarySearch(cumulative, random.nextDouble() * sum);
            Query query = all.get(slot < 0 ? -slot - 1 : slot).query();
            long start = System.nanoTime();
            engine.search(query);
            times[i] = System.nanoTime() - start;
        }
        System.out.println(name + "\n| Queries | Runs | p50 ms | p99 ms | mean ms |\n|---|---|---|---|---|");
        print("zipf", times);
    }

    private static void print(String kind, long[] nanos) {
        Arrays.sort(nanos);
        System.out.printf(Locale.ROOT, "| %s | %d | %.3f | %.3f | %.3f |%n", kind, nanos.length,
                percentile(nanos, 50) / 1e6, percentile(nanos, 99) / 1e6, Arrays.stream(nanos).average().orElse(0) / 1e6);
    }

    /** Nearest rank: the smallest value that at least p percent of the values do not exceed. */
    static long percentile(long[] sorted, int p) {
        return sorted[(int) Math.ceil(p / 100.0 * sorted.length) - 1];
    }
}

package dse;

import dse.analysis.Analyzer;
import dse.index.Document;
import dse.query.Query;
import dse.query.SearchResult;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * The oracle for the tests: answers a query by reading every document. It shares only the
 * analyzer and the parsed query with the engine, and has its own copy of the BM25 formula.
 */
public final class BruteForce {
    private final Map<String, List<String>> docs = new TreeMap<>();
    private final Map<String, Long> docFreqs = new HashMap<>();  // counted once per term
    private final double averageLength;

    public BruteForce(Collection<Document> documents) {
        for (Document d : documents) docs.put(d.id(), new Analyzer().analyze(d.title() + " " + d.body()));
        averageLength = docs.values().stream().mapToInt(List::size).average().orElse(0);
    }

    /** Score of every matching document, by id. */
    public Map<String, Double> search(Query query) {
        Map<String, Double> out = new TreeMap<>();
        docs.forEach((id, tokens) -> {
            if (matches(query, tokens)) out.put(id, score(query, tokens));
        });
        return out;
    }

    private static boolean matches(Query query, List<String> tokens) {
        return switch (query) {
            case Query.Term t -> tokens.contains(t.term());
            case Query.Phrase p -> Collections.indexOfSubList(tokens, p.terms()) >= 0;
            case Query.And a -> a.children().stream().allMatch(q -> matches(q, tokens));
            case Query.Or o -> o.children().stream().anyMatch(q -> matches(q, tokens));
        };
    }

    private double score(Query query, List<String> tokens) {
        if (!matches(query, tokens)) return 0;
        return switch (query) {
            case Query.Term t -> bm25(t.term(), tokens);
            case Query.Phrase p -> p.terms().stream().mapToDouble(t -> bm25(t, tokens)).sum();
            case Query.And a -> a.children().stream().mapToDouble(q -> score(q, tokens)).sum();
            case Query.Or o -> o.children().stream().mapToDouble(q -> score(q, tokens)).sum();
        };
    }

    private double bm25(String term, List<String> tokens) {
        double n = docs.size();
        double df = docFreqs.computeIfAbsent(term, t -> docs.values().stream().filter(d -> d.contains(t)).count());
        double tf = Collections.frequency(tokens, term);
        double idf = Math.log(1 + (n - df + 0.5) / (df + 0.5));
        return idf * tf * 2.2 / (tf + 1.2 * (0.25 + 0.75 * tokens.size() / averageLength));
    }

    /** Fails unless the result has the right total and the k best scores, each on the right document. */
    public void check(Query query, int k, SearchResult actual) {
        Map<String, Double> expected = search(query);
        List<Double> best = new ArrayList<>(expected.values());
        best.sort(Collections.reverseOrder());
        boolean totalIsRight = actual.totalIsExact()
                ? actual.totalHits() == expected.size() : actual.totalHits() <= expected.size();
        if (!totalIsRight) {
            throw new AssertionError(query + ": expected " + expected.size() + " hits, got " + actual.totalHits());
        }
        if (actual.hits().size() != Math.min(k, best.size())) {
            throw new AssertionError(query + ": wrong number of results " + actual.hits().size());
        }
        for (int i = 0; i < actual.hits().size(); i++) {
            SearchResult.Hit hit = actual.hits().get(i);
            Double own = expected.get(hit.id());
            if (own == null || Math.abs(own - hit.score()) > 1e-9 || Math.abs(best.get(i) - hit.score()) > 1e-9) {
                throw new AssertionError(query + ": rank " + i + " is " + hit + ", expected score " + best.get(i));
            }
        }
    }

    /** Few distinct words, so that phrases and intersections do match. Word "a" is in most documents. */
    public static Document randomDocument(Random random, String id) {
        StringBuilder body = new StringBuilder();
        for (int n = 1 + random.nextInt(25); n > 0; n--) body.append(randomWord(random)).append(' ');
        return new Document(id, randomWord(random), body.toString());
    }

    public static Query randomQuery(Random random, int depth) {
        int kind = random.nextInt(depth == 0 ? 2 : 4);
        if (kind == 0) return new Query.Term(randomWord(random));
        int size = 2 + random.nextInt(2);
        if (kind == 1) {
            List<String> terms = new ArrayList<>();
            for (int i = 0; i < size; i++) terms.add(randomWord(random));
            return new Query.Phrase(terms);
        }
        List<Query> children = new ArrayList<>();
        for (int i = 0; i < size; i++) children.add(randomQuery(random, depth - 1));
        return kind == 2 ? new Query.And(children) : new Query.Or(children);
    }

    private static String randomWord(Random random) {
        double skewed = random.nextDouble() * random.nextDouble();
        return String.valueOf((char) ('a' + (int) (skewed * 16)));
    }
}

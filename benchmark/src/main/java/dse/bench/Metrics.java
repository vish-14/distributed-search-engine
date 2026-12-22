package dse.bench;

import java.util.List;
import java.util.Map;

/** Ranking quality for one query, defined as in trec_eval, which BEIR uses. */
final class Metrics {
    private Metrics() {}

    /**
     * NDCG@k: the gain of each hit is its relevance divided by log2(rank + 1), and the sum is
     * divided by the best sum possible, so 1.0 means a perfect order.
     */
    static double ndcg(List<String> ranked, Map<String, Integer> relevance, int k) {
        double dcg = 0;
        for (int i = 0; i < Math.min(k, ranked.size()); i++) {
            dcg += relevance.getOrDefault(ranked.get(i), 0) / log2(i + 2);
        }
        List<Integer> ideal = relevance.values().stream().sorted((a, b) -> b - a).limit(k).toList();
        double best = 0;
        for (int i = 0; i < ideal.size(); i++) best += ideal.get(i) / log2(i + 2);
        return best == 0 ? 0 : dcg / best;
    }

    /** Share of all relevant documents that appear in the first k results. */
    static double recall(List<String> ranked, Map<String, Integer> relevance, int k) {
        long relevant = relevance.values().stream().filter(r -> r > 0).count();
        long found = ranked.stream().limit(k).filter(id -> relevance.getOrDefault(id, 0) > 0).count();
        return relevant == 0 ? 0 : (double) found / relevant;
    }

    private static double log2(double x) {
        return Math.log(x) / Math.log(2);
    }
}

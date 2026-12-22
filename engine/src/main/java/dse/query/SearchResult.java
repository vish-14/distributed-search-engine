package dse.query;

import java.util.List;

/**
 * The k best hits, best first.
 *
 * @param totalHits    how many documents matched
 * @param totalIsExact false if the search skipped documents that could not reach the top k;
 *                     totalHits is then a lower bound
 */
public record SearchResult(long totalHits, boolean totalIsExact, List<Hit> hits) {
    public record Hit(String id, String title, String snippet, double score) {}
}

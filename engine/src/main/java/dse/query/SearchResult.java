package dse.query;

import java.util.List;

/** The k best hits, best first, and how many documents matched in total. */
public record SearchResult(long totalHits, List<Hit> hits) {
    public record Hit(String id, String title, String snippet, double score) {}
}

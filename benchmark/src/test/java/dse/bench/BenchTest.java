package dse.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BenchTest {
    @Test void ndcgMatchesAHandComputedCase() {
        Map<String, Integer> relevance = Map.of("a", 1, "b", 1);
        assertEquals(1.0, Metrics.ndcg(List.of("b", "a", "x"), relevance, 10), 1e-12);
        // Hits at ranks 1 and 3: (1 + 1/2) / (1 + 1/log2(3))
        assertEquals(1.5 / (1 + Math.log(2) / Math.log(3)), Metrics.ndcg(List.of("a", "x", "b"), relevance, 10), 1e-12);
        assertEquals(0.0, Metrics.ndcg(List.of("x", "y", "a"), relevance, 2), 1e-12);
    }

    @Test void recallCountsRelevantDocumentsOnly() {
        assertEquals(0.5, Metrics.recall(List.of("a", "x"), Map.of("a", 1, "b", 1, "x", 0), 100), 1e-12);
    }

    @Test void percentileUsesNearestRank() {
        assertEquals(2, Latency.percentile(new long[] {1, 2, 3, 4}, 50));
        assertEquals(4, Latency.percentile(new long[] {1, 2, 3, 4}, 99));
    }

    @Test void stripsWikiMarkup() {
        assertEquals("Paris is the capital of France . See site",
                WikiText.strip("{{Infobox|a={{b}}}}'''Paris''' is the [[capital city|capital]] of [[France]]<ref name=\"x\">r</ref>."
                        + " [[File:a.jpg|thumb|A [[tower]]]]<!-- c --> See [http://x.org site]\n{| class=\"t\"\n| x\n|}"));
    }
}

package dse.query;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dse.BruteForce;
import dse.index.Document;
import dse.index.InMemoryIndex;
import dse.query.SearchResult.Hit;
import dse.query.Searcher.Leaf;
import dse.score.CollectionStats;
import dse.score.Similarity;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SearcherTest {
    private static List<Leaf> leaves(List<Document> documents) {
        InMemoryIndex index = new InMemoryIndex();
        documents.forEach(index::add);
        return List.of(new Leaf(index, new BitSet()));
    }

    private static SearchResult search(List<Leaf> leaves, Query query, int k, Similarity similarity) {
        return Searcher.search(leaves, query, k, similarity, Searcher.stats(leaves, query.distinctTerms()));
    }

    private static final List<Document> THREE_DOCS = List.of(
            new Document("doc1", "", "fast key value store"),
            new Document("doc2", "", "fast fast search engine index"),
            new Document("doc3", "", "search index store"));

    @Test void bm25MatchesTheHandComputedExample() {
        SearchResult result = search(leaves(THREE_DOCS), QueryParser.parse("fast search"), 10, Similarity.BM25);
        assertEquals(List.of("doc2", "doc3", "doc1"), result.hits().stream().map(Hit::id).toList());
        Map<String, Double> scores = result.hits().stream().collect(Collectors.toMap(Hit::id, Hit::score));
        assertEquals(0.4700, scores.get("doc1"), 0.00005);
        assertEquals(1.0302, scores.get("doc2"), 0.00005);
        assertEquals(0.5235, scores.get("doc3"), 0.00005);
    }

    @Test void tfIdfMatchesTheHandComputedExample() {
        SearchResult result = search(leaves(THREE_DOCS), QueryParser.parse("fast"), 10, Similarity.TF_IDF);
        double idf = Math.log(1 + 3.0 / 2);
        assertEquals("doc2", result.hits().get(0).id());
        assertEquals((1 + Math.log(2)) * idf / Math.sqrt(5), result.hits().get(0).score(), 1e-12);
        assertEquals(idf / 2, result.hits().get(1).score(), 1e-12);
    }

    @Test void phraseNeedsAdjacentTermsInOrder() {
        List<Leaf> leaves = leaves(THREE_DOCS);
        assertEquals(1, search(leaves, QueryParser.parse("\"search engine\""), 10, Similarity.BM25).totalHits());
        assertEquals(0, search(leaves, QueryParser.parse("\"engine search\""), 10, Similarity.BM25).totalHits());
        assertEquals(1, search(leaves, QueryParser.parse("\"fast fast\""), 10, Similarity.BM25).totalHits());
    }

    @Test void unknownTermsAndEmptyQueriesMatchNothing() {
        List<Leaf> leaves = leaves(THREE_DOCS);
        for (String text : List.of("missing", "fast AND missing", "\"fast missing\"", "&")) {
            assertEquals(new SearchResult(0, true, List.of()), search(leaves, QueryParser.parse(text), 10, Similarity.BM25));
        }
        assertEquals(2, search(leaves, QueryParser.parse("fast OR missing"), 10, Similarity.BM25).totalHits());
    }

    @Test void maxScoreSkipsDocumentsButKeepsTheTopK() {
        List<Document> documents = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) documents.add(new Document("d" + i, "", i % 100 == 0 ? "the rare" : "the"));
        Query query = QueryParser.parse("the rare");
        SearchResult result = search(leaves(documents), query, 5, Similarity.BM25);
        new BruteForce(documents).check(query, 5, result);
        assertEquals(List.of("d0", "d100", "d200", "d300", "d400"), result.hits().stream().map(Hit::id).toList());
        assertEquals(false, result.totalIsExact());
        // All of d0..d400 are visited until five documents with "rare" fill the heap. After that
        // only the five remaining ones with "rare" are.
        assertEquals(401 + 5, result.totalHits());

        // TF-IDF has no upper bound, so it must still visit everything.
        assertEquals(1_000, search(leaves(documents), query, 5, Similarity.TF_IDF).totalHits());
    }

    @Test void randomQueriesMatchABruteForceScan() {
        Random random = new Random(3);
        for (int round = 0; round < 40; round++) {
            List<Document> documents = new ArrayList<>();
            for (int i = 0; i < 1 + random.nextInt(80); i++) {
                documents.add(BruteForce.randomDocument(random, "d" + i));
            }
            List<Leaf> leaves = leaves(documents);
            BruteForce oracle = new BruteForce(documents);
            for (int q = 0; q < 50; q++) {
                Query query = BruteForce.randomQuery(random, 2);
                int k = 1 + random.nextInt(20);
                oracle.check(query, k, search(leaves, query, k, Similarity.BM25));
            }
        }
    }
}

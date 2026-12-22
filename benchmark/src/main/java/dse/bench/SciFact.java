package dse.bench;

import dse.analysis.Analyzer;
import dse.index.Document;
import dse.query.Query;
import dse.query.SearchResult;
import dse.score.Similarity;
import dse.server.Json;
import dse.storage.SearchIndex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.index.IndexWriter;

/** Ranking quality on the BEIR SciFact test split. Nothing is tuned: k1 and b are the usual defaults. */
final class SciFact {
    private interface Engine {
        SearchResult search(String query) throws IOException;
    }

    private static final int DEPTH = 100;

    private SciFact() {}

    /** @param data unpacked scifact folder; {@code work} is an empty folder for the indexes */
    static void run(Path data, Path work) throws IOException {
        List<Document> corpus = new ArrayList<>();
        for (Map<?, ?> d : jsonLines(data.resolve("corpus.jsonl"))) {
            corpus.add(new Document((String) d.get("_id"), (String) d.get("title"), (String) d.get("text")));
        }
        Map<String, String> queries = new HashMap<>();
        for (Map<?, ?> q : jsonLines(data.resolve("queries.jsonl"))) {
            queries.put((String) q.get("_id"), (String) q.get("text"));
        }
        Map<String, Map<String, Integer>> relevance = new HashMap<>();
        List<String> judged = Files.readAllLines(data.resolve("qrels/test.tsv"));
        for (String line : judged.subList(1, judged.size())) {
            String[] parts = line.split("\t");
            relevance.computeIfAbsent(parts[0], q -> new HashMap<>()).put(parts[1], Integer.parseInt(parts[2]));
        }
        System.out.printf("%d documents, %d test queries%n", corpus.size(), relevance.size());
        System.out.println("| Engine | NDCG@10 | Recall@100 |\n|---|---|---|");

        try (SearchIndex index = SearchIndex.open(work.resolve("dse"), SearchIndex.Options.DEFAULT)) {
            for (Document d : corpus) index.add(d);
            index.commit();
            // Claims are plain sentences, not query syntax, so search for any of their words.
            Analyzer analyzer = new Analyzer();
            for (Similarity similarity : Similarity.values()) {
                report("This engine, " + similarity, queries, relevance,
                        text -> index.search(Query.anyOf(analyzer.analyze(text)), DEPTH, similarity));
            }
        }
        lucene("Lucene BM25, StandardAnalyzer", new StandardAnalyzer(), corpus, work.resolve("standard"), queries, relevance);
        lucene("Lucene BM25, EnglishAnalyzer (stemming, stop words)", new EnglishAnalyzer(), corpus,
                work.resolve("english"), queries, relevance);
    }

    private static void lucene(String name, org.apache.lucene.analysis.Analyzer analyzer, List<Document> corpus,
                               Path directory, Map<String, String> queries,
                               Map<String, Map<String, Integer>> relevance) throws IOException {
        try (IndexWriter writer = LuceneIndex.writer(directory, analyzer, 64)) {
            for (Document d : corpus) writer.addDocument(LuceneIndex.convert(d));
        }
        try (LuceneIndex index = new LuceneIndex(directory)) {
            report(name, queries, relevance, text -> index.search(Query.anyOf(terms(analyzer, text)), DEPTH));
        }
    }

    private static List<String> terms(org.apache.lucene.analysis.Analyzer analyzer, String text) throws IOException {
        List<String> out = new ArrayList<>();
        try (TokenStream tokens = analyzer.tokenStream("text", text)) {
            CharTermAttribute term = tokens.addAttribute(CharTermAttribute.class);
            tokens.reset();
            while (tokens.incrementToken()) out.add(term.toString());
            tokens.end();
        }
        return out;
    }

    private static void report(String name, Map<String, String> queries,
                               Map<String, Map<String, Integer>> relevance, Engine engine) throws IOException {
        double ndcg = 0;
        double recall = 0;
        for (var judged : relevance.entrySet()) {
            List<String> ranked = engine.search(queries.get(judged.getKey())).hits().stream()
                    .map(SearchResult.Hit::id).toList();
            ndcg += Metrics.ndcg(ranked, judged.getValue(), 10);
            recall += Metrics.recall(ranked, judged.getValue(), DEPTH);
        }
        System.out.printf(Locale.ROOT, "| %s | %.4f | %.4f |%n", name, ndcg / relevance.size(), recall / relevance.size());
    }

    private static List<Map<?, ?>> jsonLines(Path file) throws IOException {
        List<Map<?, ?>> out = new ArrayList<>();
        for (String line : Files.readAllLines(file)) out.add((Map<?, ?>) Json.parse(line));
        return out;
    }
}

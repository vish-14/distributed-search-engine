package dse.server;

import dse.index.Document;
import dse.query.QueryParser;
import dse.score.Similarity;
import dse.storage.SearchIndex;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Serves one index on this machine: a shard, or a whole single-node search engine. */
final class LocalBackend implements Backend {
    private final SearchIndex index;

    LocalBackend(SearchIndex index) {
        this.index = index;
    }

    @Override public SearchResponse search(String query, int k) {
        return new SearchResponse(index.search(QueryParser.parse(query), k, Similarity.BM25), List.of());
    }

    @Override public void add(List<Document> documents) throws IOException {
        for (Document d : documents) index.add(d);
        index.commit();
    }

    @Override public void delete(String id) throws IOException {
        index.delete(id);
        index.commit();
    }

    @Override public Map<String, Object> stats() {
        SearchIndex.Stats s = index.stats();
        return Map.of("documents", s.liveDocs(), "deletedDocuments", s.deletedDocs(),
                "segments", s.segments(), "sizeInBytes", s.sizeInBytes(),
                "cacheHits", s.cacheHits(), "cacheMisses", s.cacheMisses());
    }

    @Override public String health() {
        return "ok";
    }
}

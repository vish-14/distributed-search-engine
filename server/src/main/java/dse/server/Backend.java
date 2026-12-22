package dse.server;

import dse.index.Document;
import dse.query.SearchResult;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** What the HTTP API needs. Implemented by a local index and by the coordinator. */
interface Backend {
    /** @param failedShards shards that did not answer; if there are any, the result is partial */
    record SearchResponse(SearchResult result, List<String> failedShards) {}

    SearchResponse search(String query, int k) throws IOException;

    /** Returns once the documents are durable and searchable. */
    void add(List<Document> documents) throws IOException;

    void delete(String id) throws IOException;

    Map<String, Object> stats() throws IOException;

    /** "ok", "degraded" (some shards are down) or "down". */
    String health();

    /** The request was valid but shards needed for it did not answer. */
    final class UnavailableException extends IOException {
        private static final long serialVersionUID = 1;

        UnavailableException(String message) {
            super(message);
        }
    }
}
